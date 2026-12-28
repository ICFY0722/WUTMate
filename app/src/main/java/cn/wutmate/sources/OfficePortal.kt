package cn.wutmate.sources

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.*
import cn.wutmate.domain.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.net.URI

internal const val EXAM_PATH="/jwapp/sys/wdkwapp/*default/index.do"
internal const val EXAM_LOGIN="https://zhlgd.whut.edu.cn/tpass/login?service=https%3A%2F%2Fjwxt.whut.edu.cn%2Fjwapp%2Fsys%2Fwdkwapp%2F*default%2Findex.do%3FforceCas%3D1%23%2Fwdks"
private const val EXAM_HOME="https://jwxt.whut.edu.cn$EXAM_PATH?forceCas=1#/wdks"
internal fun officialPage(url:String,exam:Boolean)=schoolAddress(url) &&
    URI(url).let{it.host==OFFICE_HOST && it.rawPath==if(exam)EXAM_PATH else URI(OFFICE_HOME).rawPath}

// The only outputs are the official JSON responses. No DOM access, external
// script, JS bridge, untrusted URL or credentials are passed to the page.
internal fun portalScript(exam:Boolean,term:String,number:String,selectStudent:Boolean=false):String{
    require(term.matches(Regex("20[0-9]{2}-20[0-9]{2}-[0-9]{1,2}")))
    require(number.matches(Regex("[A-Za-z0-9_-]{3,40}")))
    val path=if(exam)EXAM_PATH else URI(OFFICE_HOME).rawPath
    val query=if(exam)"""
        const jq=window.jQuery || window.$;
        if(!jq || !jq.jwAjax || !window.CACHE_DQXNXQ || !window.CACHE_DQXNXQ.XNXQDM)return 'wait';
        if(String(window.CACHE_DQXNXQ.XNXQDM)!=='$term')return 'term';
        begin(async()=>{
          await identity();
          return await new Promise((resolve,reject)=>jq.jwAjax({
            url:'/api/wdks/queryMyExamArrangeMent.do',data:{XNXQDM:'$term'},successMsg:'',
            success:resolve,error:()=>reject('exam')
          }));
        });
    """ else """
        begin(async()=>{
          await identity();
          if($selectStudent){
          const role=await fetch('/jwapp/sys/homeapp/api/home/changeAppRole.do?appRole=ef212c48c8f84be79acbd9d81b090f51',
            {method:'POST',headers:{'Content-Type':'application/x-www-form-urlencoded'},credentials:'same-origin',redirect:'error'});
          if(!role.ok)throw 'role';
          }
          await identity();
          const timetable=await post('/jwapp/sys/kcbcxby/modules/xskcb/cxxskcb.do','XH=$number&XNXQDM=$term');
          const calendar=await post('/jwapp/sys/kcbcxby/modules/xskcb/cxxljc.do','XN=${term.substringBeforeLast('-')}&XQ=${term.substringAfterLast('-')}');
          return {timetable,calendar};
        });
    """
    return """
      (function(){
        if(location.origin!=='https://jwxt.whut.edu.cn'||location.pathname!=='$path'||window!==top)return 'stop';
        if(window.__mateQuery)return window.__mateQuery;
        async function identity(){
          const r=await fetch('/jwapp/sys/homeapp/api/home/currentUser.do',
              {headers:{'Fetch-Api':'true'},credentials:'same-origin',redirect:'error',cache:'no-store'});
          const d=(await r.json()).datas;
          if(!d || String(d.userId)!=='$number' || !d.welcomeInfo || d.welcomeInfo.xnxqdm!=='$term')throw 'identity';
        }
        async function post(url,body){
          const r=await fetch(url,{method:'POST',body,credentials:'same-origin',redirect:'error',
            headers:{'Content-Type':'application/x-www-form-urlencoded; charset=UTF-8',
              'Accept':'application/json, text/javascript, */*; q=0.01','X-Requested-With':'XMLHttpRequest'}});
          if(!r.ok)throw 'query';
          return r.json();
        }
        function begin(op){
          window.__mateQuery='wait';
          op().then(async result=>{
            await identity();
            window.__mateQuery=JSON.stringify(result||{}).length>1200000?'limit':{result};
          }).catch(code=>{window.__mateQuery=['identity','role','exam'].includes(code)?code:'query'});
        }
        $query
        return 'wait';
      })()
    """
}

internal class OfficePortal(private val app:Context,private val selectStudent:Boolean=false,private val create:(Context)->WebView={WebView(it)}){
    private var courses:JsonObject?=null
    suspend fun read(api:OfficeApi,term:String,id:String):JsonObject {
        val exam=api==OfficeApi.EXAMS
        require(exam || api==OfficeApi.LESSONS || api==OfficeApi.TERM)
        val data=if(exam){
            // The exam application has its own CAS service. Use existing SSO only.
            try{query(true,term,id,EXAM_LOGIN)}
            catch(_:OfficeExpired){query(true,term,id,EXAM_HOME)}
        }else courses?:query(false,term,id).also{courses=it}
        return if(exam)data else data[if(api==OfficeApi.TERM)"calendar" else "timetable"]?.jsonObject
            ?:throw OfficeProblem("本科应用未返回课表或校历")
    }

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun query(exam:Boolean,term:String,id:String,entrance:String=OFFICE_HOME):JsonObject=withContext(Dispatchers.Main.immediate){
        val script=portalScript(exam,term,id,selectStudent)
        val label=if(exam)"考务" else "课表"
        val page=create(app)
        var error=""
        var ready=false
        try{
            page.settings.apply{
                javaScriptEnabled=true
                domStorageEnabled=true
                allowFileAccess=false
                allowContentAccess=false
                mixedContentMode=WebSettings.MIXED_CONTENT_NEVER_ALLOW
                cacheMode=WebSettings.LOAD_NO_CACHE
            }
            CookieManager.getInstance().setAcceptThirdPartyCookies(page,false)
            page.webViewClient=object:WebViewClient(){
                override fun shouldOverrideUrlLoading(v:WebView,r:WebResourceRequest)=!schoolAddress(r.url.toString())
                override fun shouldInterceptRequest(v:WebView,r:WebResourceRequest):WebResourceResponse?=
                    if(schoolAddress(r.url.toString()))null else WebResourceResponse("text/plain","utf-8",null)
                override fun onPageStarted(v:WebView,url:String,icon:android.graphics.Bitmap?){
                    ready=false
                    if(!schoolAddress(url)){error="校方跳转地址不受支持";v.stopLoading()}
                }
                override fun onPageFinished(v:WebView,url:String){
                    if(url.substringBefore('#')!=v.url?.substringBefore('#'))return
                    if(url.startsWith("$AUTH_ORIGIN/"))error="认证"
                    ready=officialPage(url,exam)
                }
                override fun onReceivedHttpError(v:WebView,r:WebResourceRequest,e:WebResourceResponse){
                    if(r.isForMainFrame)error="${label}入口返回 HTTP ${e.statusCode}"
                }
                override fun onReceivedError(v:WebView,r:WebResourceRequest,e:WebResourceError){
                    if(r.isForMainFrame)error="${label}入口连接失败"
                }
            }
            page.loadUrl(entrance)
            withTimeoutOrNull(23_000){
                var result:JsonObject?=null
                while(result==null){
                    delay(300)
                    if(error=="认证")throw OfficeExpired()
                    if(error.isNotEmpty())throw OfficeProblem(error)
                    if(!ready || !officialPage(page.url.orEmpty(),exam))continue
                    val raw=suspendCancellableCoroutine<String>{c->
                        page.evaluateJavascript(script){if(c.isActive)c.resumeWith(Result.success(it.orEmpty()))}
                    }
                    if(!officialPage(page.url.orEmpty(),exam))continue
                    if(raw.length>1_500_000)throw OfficeProblem("教务返回内容过大")
                    when(raw.trim('"')){
                        "wait","null",""->continue
                        "identity"->throw OtherStudent()
                        "term"->throw OfficeProblem("考务学期和本学期不一致")
                        "role"->throw OfficeProblem("未能进入本科生教务")
                        "exam"->throw OfficeProblem("考务应用查询失败")
                        "query","limit","stop"->throw OfficeProblem("${label}应用未返回可用数据")
                        else->result=withContext(Dispatchers.Default){
                            Json.parseToJsonElement(raw).jsonObject["result"]?.jsonObject
                                ?:throw OfficeProblem("${label}应用数据不完整")
                        }
                    }
                }
                result
            }?:throw OfficeProblem("${label}应用加载超时")
        }finally{page.stopLoading();page.destroy()}
    }
}
