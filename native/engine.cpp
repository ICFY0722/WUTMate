// WUT Mate. Only UTF-8 byte arrays cross the JNI boundary. No content is logged.
#include "llama.h"
#include <jni.h>
#include <algorithm>
#include <atomic>
#include <chrono>
#include <memory>
#include <mutex>
#include <string>
#include <vector>

namespace {
std::mutex gate;
std::atomic<bool> cancelled{false};
std::once_flag backend;
std::unique_ptr<llama_model, decltype(&llama_model_free)> model(nullptr, llama_model_free);
std::string current;
std::string bytes(JNIEnv* env, jbyteArray x) {
    if(!x) return {};
    std::string s(env->GetArrayLength(x),'\0');
    env->GetByteArrayRegion(x, 0, static_cast<jsize>(s.size()), reinterpret_cast<jbyte*>(s.data()));
    return s;
}
jbyteArray reply(JNIEnv *env, const std::string &s) {
    auto out=env->NewByteArray(static_cast<jsize>(s.size()));
    if(out) env->SetByteArrayRegion(out,0,static_cast<jsize>(s.size()),reinterpret_cast<const jbyte*>(s.data()));
    return out;
}
}

extern "C" JNIEXPORT void JNICALL Java_cn_wutmate_ai_Native_stop(JNIEnv*, jobject) {
    cancelled.store(true);
}
extern "C" JNIEXPORT void JNICALL Java_cn_wutmate_ai_Native_release(JNIEnv*, jobject) {
    std::lock_guard<std::mutex> guard(gate);
    current.clear();
    model.reset();
}
extern "C" JNIEXPORT jbyteArray JNICALL Java_cn_wutmate_ai_Native_infer(
        JNIEnv *env, jobject, jbyteArray file, jbyteArray sys, jbyteArray input,
        jint threads, jint limit, jintArray metrics) {
    std::lock_guard<std::mutex> guard(gate);
    cancelled.store(false);
    try {
        std::call_once(backend, [](){
            llama_log_set([](ggml_log_level, const char*, void*){}, nullptr);
            llama_backend_init();
        });
        const auto path=bytes(env,file);
        if(!model || path!=current) {
            model.reset();
            auto params=llama_model_default_params();
            params.n_gpu_layers=0;
            params.load_mode=LLAMA_LOAD_MODE_MMAP;
            params.progress_callback=[](float,void*){return !cancelled.load();};
            model.reset(llama_model_load_from_file(path.c_str(),params));
            if(!model) return nullptr;
            current=path;
        }
        const std::string system=bytes(env,sys), message=bytes(env,input);
        llama_chat_message chat[]={{"system",system.c_str()},{"user",message.c_str()}};
        std::string prompt(system.size()+message.size()+4096,'\0');
        const char *t=llama_model_chat_template(model.get(),nullptr);
        auto n=llama_chat_apply_template(t,chat,2,true,prompt.data(),(int)prompt.size());
        if(n<=0 || n>(int)prompt.size()) {
            prompt="<|im_start|>system\n"+system+"<|im_end|>\n<|im_start|>user\n"+message+"<|im_end|>\n<|im_start|>assistant\n";
        } else prompt.resize(n);
        const auto vocab=llama_model_get_vocab(model.get());
        const int capacity=std::min(3072, llama_model_n_ctx_train(model.get()));
        std::vector<llama_token> tok(capacity);
        n=llama_tokenize(vocab,prompt.c_str(),(int)prompt.size(),tok.data(),capacity,true,true);
        if(n<=0 || n>=capacity-4) return nullptr;
        auto cp=llama_context_default_params();
        cp.n_ctx=std::min(capacity,((n+limit+127)/128)*128);
        cp.n_batch=128; cp.n_ubatch=128;
        cp.n_threads=cp.n_threads_batch=std::clamp((int)threads,1,6);
        cp.abort_callback=[](void*){return cancelled.load();};
        std::unique_ptr<llama_context,decltype(&llama_free)> ctx(llama_init_from_model(model.get(),cp),llama_free);
        if(!ctx) return nullptr;
        std::unique_ptr<llama_sampler,decltype(&llama_sampler_free)> sampler(llama_sampler_init_greedy(),llama_sampler_free);
        std::unique_ptr<llama_batch_ext,decltype(&llama_batch_ext_free)> batch(llama_batch_ext_init(ctx.get()),llama_batch_ext_free);
        if(!batch) return nullptr;
        auto process=[&](const llama_token *tokens, int count, int start) {
            llama_batch_ext_clear(batch.get());
            for(int i=0; i<count; i++) {
                const int idx=llama_batch_ext_add_token(batch.get(),0,tokens[i]);
                const llama_pos p=start+i;
                if(idx<0 || !llama_batch_ext_set_pos(batch.get(),idx,&p)) return false;
            }
            if(!llama_batch_ext_set_output_logits(batch.get(),count-1,true)) return false;
            return llama_process(ctx.get(),LLAMA_PROCESS_TYPE_DECODE,batch.get())==0;
        };
        for(int pos=0; pos<n; pos+=128) {
            if(cancelled.load() || !process(tok.data()+pos,std::min(n-pos,128),pos)) return nullptr;
        }
        std::string result;
        int generated=0;
        const auto expiry=std::chrono::steady_clock::now()+std::chrono::seconds(120);
        while(generated<std::min((int)limit,capacity-n-1)) {
            if(cancelled.load() || std::chrono::steady_clock::now()>expiry) return nullptr;
            auto id=llama_sampler_sample(sampler.get(),ctx.get(),-1);
            if(llama_vocab_is_eog(vocab,id)) break;
            char piece[4096];
            auto size=llama_token_to_piece(vocab,id,piece,sizeof(piece),0,false);
            if(size<0) return nullptr;
            result.append(piece,size); generated++;
            if(!process(&id,1,n+generated-1)) return nullptr;
        }
        jint counts[2]={n,generated};
        if(metrics && env->GetArrayLength(metrics)>=2) env->SetIntArrayRegion(metrics,0,2,counts);
        return reply(env,result);
    } catch(...) {
        model.reset();
        current.clear();
        return nullptr;
    }
}
