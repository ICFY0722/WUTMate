package cn.wutmate.ai

import android.app.ActivityManager
import android.content.Context
import android.net.*
import android.os.*
import android.os.SystemClock
import androidx.work.*
import cn.wutmate.MateApp
import cn.wutmate.domain.*
import cn.wutmate.domain.Data
import cn.wutmate.io.Documents
import cn.wutmate.mate
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.*
import java.io.File
import kotlinx.coroutines.flow.update
import java.util.Locale
import java.util.concurrent.TimeUnit

data class CatalogModel(val id:String,val name:String,val repo:String,val file:String,val size:Long,val sha:String){
    val url get()="https://huggingface.co/Qwen/$repo/resolve/main/$file"
}
val catalog=listOf(
    CatalogModel("q25-small","Qwen2.5 · 0.5B Q4_K_M","Qwen2.5-0.5B-Instruct-GGUF","qwen2.5-0.5b-instruct-q4_k_m.gguf",491400032L,"74a4da8c9fdbcd15bd1f6d01d621410d31c6fc00986f5eb687824e7b93d7a9db"),
    CatalogModel("q3-small","Qwen3 · 0.6B Q8_0","Qwen3-0.6B-GGUF","Qwen3-0.6B-Q8_0.gguf",639446688L,"9465e63a22add5354d9bb4b99e90117043c7124007664907259bd16d043bb031"),
    CatalogModel("q25-mid","Qwen2.5 · 1.5B Q4_K_M","Qwen2.5-1.5B-Instruct-GGUF","qwen2.5-1.5b-instruct-q4_k_m.gguf",1117320736L,"6a1a2eb6d15622bf3c96857206351ba97e1af16c30d7a74ee38970e434e9407e"),
    CatalogModel("q3-mid","Qwen3 · 1.7B Q8_0","Qwen3-1.7B-GGUF","Qwen3-1.7B-Q8_0.gguf",1834426016L,"061b54daade076b5d3362dac252678d17da8c68f07560be70818cace6590cb1a")
)
fun Long.space():String=if(this>1024L*1024*1024)"%.2f GB".format(Locale.ROOT,this/1073741824.0)else "%.1f MB".format(Locale.ROOT,this/1048576.0)
fun Context.ram()=ActivityManager.MemoryInfo().also {getSystemService(ActivityManager::class.java).getMemoryInfo(it)}
fun Context.onWifi():Boolean {
    val mgr=getSystemService(ConnectivityManager::class.java)
    return mgr.getNetworkCapabilities(mgr.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)==true
}
fun Context.model(id:String,part:Boolean=false):File {
    require(id.matches(Regex("[a-z0-9-]{3,60}")))
    return File(File(filesDir,"models").also {it.mkdirs()},id+if(part)".part"else ".gguf")
}
fun File.gguf():Boolean {
    if(length()<1_048_576)return false
    val header=ByteArray(8)
    return inputStream().use{it.read(header)==8} && String(header,0,4,Charsets.US_ASCII)=="GGUF" &&
        header[4].toInt() in 2..3 && header.drop(5).all{ it.toInt()==0 }
}
fun Intelligence.record(file:ModelFile)=copy(models=listOf(file)+models.filterNot{it.id==file.id})
internal const val READY="已就绪"
internal const val PAUSED="已暂停"
internal const val FAILED="无法下载，可改用文件导入"
internal const val CORRUPT="校验失败，请重新下载"
internal const val STORAGE_LOW="存储空间不足，已暂停"
internal fun ModelFile.downloading()=status !in setOf(READY,PAUSED,FAILED,CORRUPT,STORAGE_LOW)
internal fun ModelFile.owns(token:String)=request==token && downloading()

object ModelFiles {
    val progress=MutableStateFlow<Map<String,Long>>(emptyMap())
    // Only one network transfer at a time. Commands stay responsive while a socket is waiting.
    private val downloads=Mutex()
    private val imports=Mutex()
    private val commands=Mutex()
    private val active=mutableMapOf<String,Job>()
    private fun Data.file(id:String)=ai.models.firstOrNull{it.id==id}
    private fun Data.replace(m:ModelFile)=copy(ai=ai.record(m))
    private val client by lazy {
        OkHttpClient.Builder().followSslRedirects(false).retryOnConnectionFailure(false)
            .readTimeout(50,TimeUnit.SECONDS).callTimeout(8,TimeUnit.MINUTES).build()
    }

    suspend fun select(app:MateApp,id:String)=withContext(Dispatchers.IO){
        commands.withLock {
            app.store.update { d->
                val chosen=d.file(id)
                require(chosen!=null && chosen.status==READY && app.model(id).length()==chosen.size){"模型不可用，请重新导入"}
                d.copy(ai=d.ai.copy(active=id))
            }
            Local.release()
        }
    }

    suspend fun import(app:MateApp,uri:Uri)=withContext(Dispatchers.IO){
        require(uri.scheme=="content")
        imports.withLock {
            val name=Documents.name(app,uri).replace(Regex("[\\p{C}]"),"").trim().ifBlank{"本地模型"}
            val id=newId()
            val temp=app.model(id,true)
            val free=app.modelSpace()
            checkRequired(free,1_048_576)
            val known=catalog.find{it.file.equals(name,true)}
            try {
                val input=requireNotNull(app.contentResolver.openInputStream(uri)){"无法读取模型文件"}
                input.use { copyModel(it,temp,free,app::checkFreeSpace) }
                require(temp.gguf()){"无法识别量化模型，请检查文件格式"}
                val hash=temp.digestHex()
                require(known==null || known.sha==hash && known.size==temp.length()){"官方同名文件校验不符，请从可信来源重新下载"}
                ensureActive()
                commands.withLock {
                    val current=app.store.load().ai
                    val previous=current.models.firstOrNull{it.hash==hash && it.status==READY && app.model(it.id).length()==temp.length()}
                    ensureActive()
                    withContext(NonCancellable) {
                        if(previous!=null){
                            app.store.update{it.copy(ai=it.ai.copy(active=previous.id))}
                        } else {
                            val f=ModelFile(id,name,temp.length(),hash,READY,temp.length())
                            val destination=app.model(id)
                            check(temp.renameTo(destination))
                            try {app.store.update{it.copy(ai=it.ai.record(f).copy(active=id))}}
                            catch(e:Exception){destination.delete();throw e}
                        }
                    }
                }
                Local.release()
            } finally {temp.delete()}
        }
    }

    suspend fun enqueue(app:MateApp,m:CatalogModel)=withContext(Dispatchers.IO){
        require(m in catalog)
        val free=app.modelSpace()
        val request=OneTimeWorkRequestBuilder<ModelWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setInputData(workDataOf("id" to m.id)).setBackoffCriteria(BackoffPolicy.LINEAR,30,TimeUnit.SECONDS).build()
        val token=request.id.toString()
        commands.withLock {
            val current=app.store.load()
            if(current.ai.models.any{it.hash==m.sha && it.status==READY && app.model(it.id).length()==it.size})
                return@withLock
            if(current.file(m.id)?.downloading()==true)return@withLock
            val offset=app.model(m.id,true).length().takeIf{it in 0..m.size}?:0L
            checkRequired(free,m.size-offset)
            val status=if(current.ai.wifi && !app.onWifi())"等待无线局域网" else "等待下载"
            val item=ModelFile(m.id,m.name,m.size,m.sha,status,offset,token)
            ensureActive()
            withContext(NonCancellable) {
                app.store.update{it.replace(item)}
                try{
                    WorkManager.getInstance(app).enqueueUniqueWork("download-"+m.id,ExistingWorkPolicy.REPLACE,request)
                        .result.get(15,TimeUnit.SECONDS)
                }catch(e:Exception){
                    app.store.update{if(it.file(m.id)?.owns(token)==true)it.replace(item.copy(status=FAILED))else it}
                    throw e
                }
            }
        }
        Unit
    }

    suspend fun pause(app:MateApp,m:ModelFile)=withContext(Dispatchers.IO){
        val job=commands.withLock {
            val now=app.store.load().file(m.id)
            if(now==null || !now.owns(m.request))return@withLock null
            withContext(NonCancellable) {
                app.store.update{it.replace(now.copy(status=PAUSED,bytes=app.model(m.id,true).length()))}
                val task=active[m.id]
                task?.cancel()
                WorkManager.getInstance(app).cancelUniqueWork("download-"+m.id)
                task
            }
        }
        job?.join()
        commands.withLock {
            app.store.update {d->
                val f=d.file(m.id)
                if(f?.request==m.request && f.status==PAUSED)d.replace(f.copy(bytes=app.model(m.id,true).length()))else d
            }
        }
        Unit
    }

    suspend fun remove(app:MateApp,id:String,onlyIncomplete:Boolean=false)=withContext(Dispatchers.IO) {
        val before=app.store.load().file(id)?:return@withContext
        if(before.downloading())pause(app,before)
        commands.withLock {
            val current=app.store.load().file(id)?:return@withLock
            if(onlyIncomplete && current.status==READY)return@withLock
            require(current.request==before.request && !current.downloading() &&
                (before.status==READY)==(current.status==READY)){"下载状态已变化，请重新选择"}
            if(current.status==READY)Local.release()
            ensureActive()
            withContext(NonCancellable){
                for(file in listOf(app.model(id,true),app.model(id)))require(!file.exists()||file.delete()){"无法移除模型文件"}
                app.store.update {s->s.copy(ai=s.ai.copy(active=s.ai.active.takeUnless{it==id}.orEmpty(),models=s.ai.models.filterNot{it.id==id}))}
                progress.update{it-id}
            }
        }
    }

    suspend fun clearParts(app:MateApp)=withContext(Dispatchers.IO){
        imports.withLock {
            val incomplete=app.store.load().ai.models.filter {it.status!=READY}
            for(m in incomplete)remove(app,m.id,onlyIncomplete=true)
            commands.withLock {
                val ids=app.store.load().ai.models.mapTo(mutableSetOf()){it.id}
                File(app.filesDir,"models").listFiles()?.filter{it.extension=="part" && it.nameWithoutExtension !in ids}?.forEach{
                    require(it.delete()||!it.exists()){"部分缓存无法移除，请稍后再试"}
                }
            }
            Local.release()
        }
    }

    /** Recover a stopped enqueue after a process exit. Never re-enable a paused download. */
    suspend fun reconcile(app:MateApp)=withContext(Dispatchers.IO) {
        val wm=WorkManager.getInstance(app)
        val existing=app.store.load().ai.models
        for(m in existing){
            if(m.status==READY && app.model(m.id).length()!=m.size){
                commands.withLock {
                    app.store.update {d->
                        if(d.file(m.id)!=m)d else d.copy(ai=d.ai.copy(
                            models=d.ai.models.filterNot{it.id==m.id},active=d.ai.active.takeUnless{it==m.id}.orEmpty()
                        )).issue("本地模型文件缺失，请重新下载或导入")
                    }
                }
            }else if(m.downloading()) {
                commands.withLock {
                    if(app.store.load().file(m.id)!=m)return@withLock
                    val stillScheduled=runCatching {
                        wm.getWorkInfosForUniqueWork("download-"+m.id).get(12,TimeUnit.SECONDS)
                            .any{!it.state.isFinished && it.id.toString()==m.request}
                    }.getOrNull()
                    if(stillScheduled==false)app.store.update {d->
                        if(d.file(m.id)!=m)d else d.replace(m.copy(status=PAUSED,bytes=app.model(m.id,true).length()))
                    }
                }
            }
        }
    }

    private suspend fun mark(app:MateApp,m:CatalogModel,token:String,message:String) {
        val bytes=app.model(m.id,true).length()
        app.store.update {d->
            val existing=d.file(m.id)
            if(existing==null||!existing.owns(token))d else d.replace(existing.copy(status=message,bytes=bytes))
        }
    }

    internal suspend fun runDownload(app:MateApp,m:CatalogModel,token:String,attempt:Int):ListenableWorker.Result=
        withContext(Dispatchers.IO) {
            downloads.withLock {
                val key=m.id
                val scopeJob=currentCoroutineContext().job
                val started=commands.withLock {
                    if(app.store.load().file(key)?.owns(token)!=true)false
                    else {active[key]=scopeJob;true}
                }
                if(!started)return@withLock ListenableWorker.Result.success()
                val temp=app.model(key,true)
                val target=app.model(key)
                fun wifiMissing()=app.store.state.value?.ai?.wifi!=false && !app.onWifi()
                suspend fun retry(why:String):ListenableWorker.Result {
                    mark(app,m,token,why)
                    return ListenableWorker.Result.retry()
                }
                try{
                    // If a process died after the atomic rename, validate the finished file in place.
                    val recover=target.length()==m.size && target.validFor(m)
                    if(!recover){
                        if(temp.length()>m.size)check(temp.delete())
                        if(temp.length()<m.size){
                            if(wifiMissing())return@withLock retry("等待无线局域网")
                            checkRequired(app.modelSpace(),m.size-temp.length())
                            mark(app,m,token,"下载中")
                            val start=SystemClock.elapsedRealtime()
                            var tick=0L
                            var limit=0L
                            var reason="等待继续"
                            val done=transfer(client,m.url,m.size,temp){written->
                                val elapsed=SystemClock.elapsedRealtime()
                                if(written>=limit){app.checkFreeSpace();limit=written+32*1024*1024}
                                if(elapsed-tick>=750 || written==0L){
                                    tick=elapsed
                                    progress.update{it+(key to written)}
                                    if(wifiMissing()){reason="等待无线局域网";return@transfer false}
                                    if(elapsed-start>7*60*1000)return@transfer false
                                }
                                true
                            }
                            if(!done)return@withLock retry(reason)
                        }
                        mark(app,m,token,"校验中")
                        if(!temp.validFor(m)){
                            ensureActive()
                            temp.delete()
                            mark(app,m,token,CORRUPT)
                            return@withLock ListenableWorker.Result.failure()
                        }
                    }
                    commands.withLock finish@{
                        ensureActive()
                        if(app.store.load().file(key)?.owns(token)!=true)return@finish
                        withContext(NonCancellable) {
                            if(!recover)check(temp.renameTo(target))
                            app.store.update {s->
                                val item=ModelFile(key,m.name,m.size,m.sha,READY,m.size)
                                s.copy(ai=s.ai.record(item).copy(active=s.ai.active.ifBlank{key}))
                            }
                            if(recover)temp.delete()
                        }
                    }
                    ListenableWorker.Result.success()
                }catch(e:CancellationException){throw e}
                catch(_:NotEnoughSpace){
                    mark(app,m,token,STORAGE_LOW)
                    ListenableWorker.Result.failure()
                }catch(_:Exception) {
                    ensureActive()
                    if(attempt<4)retry("连接中断，等待重试")
                    else {mark(app,m,token,FAILED);ListenableWorker.Result.failure()}
                }finally{
                    withContext(NonCancellable){
                        commands.withLock{active.remove(key);progress.update{it-key}}
                    }
                }
            }
        }
}

class ModelWorker(ctx:Context,input:WorkerParameters):CoroutineWorker(ctx,input) {
    override suspend fun doWork():Result {
        val key=inputData.getString("id")?:return Result.failure()
        val model=catalog.firstOrNull{it.id==key}?:return Result.failure()
        return ModelFiles.runDownload(applicationContext.mate,model,id.toString(),runAttemptCount)
    }
}
