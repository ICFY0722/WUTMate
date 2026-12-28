package cn.wutmate.sources

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.MutableContextWrapper
import androidx.core.net.toUri
import android.webkit.*
import androidx.core.app.NotificationCompat
import cn.wutmate.MateApp
import cn.wutmate.R
import cn.wutmate.domain.*
import cn.wutmate.notify.launchIntent
import kotlinx.coroutines.*
import org.json.JSONArray

// Only runs on the public login form. No script sees any authenticated page,
// extracts a field value, reads SMS, or has access to an Android JS interface.
// The secret is sent over a private port, never interpolated into executable JS.
private const val FORM_CHECKS="""
const el=id=>document.getElementById(id);
const visible=n=>!!(n && n.getClientRects().length && getComputedStyle(n).visibility!=='hidden');
const verify=()=>['PM1','captcha','captchaResponse','verifyCode','smsCode','code','validateCode','captchaImg'].some(id=>visible(el(id))) ||
  Array.from(document.querySelectorAll('input')).some(n=>visible(n)&&n.id!=='un'&&n.id!=='pd'&&
    /验证码|校验码|captcha|one-time-code|动态码|短信/i.test([n.placeholder,n.name,n.autocomplete,n.id].join(' ')));
const trusted=()=>window===top && location.href==='$OFFICE_LOGIN';
const rejected=()=>/密码错误|密码不正确|账号或密码|用户名或密码|Incorrect Password|已锁定/.test((el('errormsghide')||{}).textContent||'');
"""

internal const val AUTH_STEP="""(function(){
$FORM_CHECKS
if(!trusted())return 'stop';
if(rejected())return 'rejected';
if(visible(el('PM1')) || (verify() && (!visible(el('un')) || !visible(el('pd')))))return 'verify';
const account=el('un'),pass=el('pd'),button=el('index_login_btn');
if(!visible(account)||!visible(pass)||!visible(button)){
  const tab=el('password_login');
  if(visible(tab)&&!window.__mateTab){window.__mateTab=true;tab.click();}
  return 'wait';
}
const valid=()=>trusted() && pass.type==='password' && account instanceof HTMLInputElement &&
  pass instanceof HTMLInputElement && !account.disabled && !pass.disabled && !button.disabled &&
  visible(account)&&visible(pass)&&visible(button) && account===el('un') && pass===el('pd') &&
  button===el('index_login_btn') && [pass.form,account.form,el('loginForm')].every(f=>!f ||
    (new URL(f.action,location.href).origin===location.origin && new URL(f.action,location.href).pathname==='/tpass/login'));
if(!valid() || window.__matePort)return 'stop';
window.__matePort=true;
window.addEventListener('message',function bind(e){
  if(e.data!=='mate-school-v1'||e.ports.length!==1||!valid())return;
  window.removeEventListener('message',bind);
  const port=e.ports[0];
  port.onmessage=function(m){
    port.close();
    if(!valid()||rejected())return;
    const pair=JSON.parse(m.data);
    [account,pass].forEach((node,i)=>{
      node.value=pair[i];
      ['input','change'].forEach(k=>node.dispatchEvent(new Event(k,{bubbles:true})));
    });
    if(valid()&&!verify())button.click();
  };
  port.postMessage('ready');
});
return 'ready';
})()"""

internal const val AUTH_PROGRESS="""(function(){
$FORM_CHECKS
if(!trusted())return 'stop';
if(rejected())return 'rejected';
if(verify())return 'verify';
return 'wait';
})()"""

private suspend fun WebView.checkForm(script:String)=suspendCancellableCoroutine<String>{ c->
    evaluateJavascript(script){ if(c.isActive)c.resumeWith(Result.success(it.orEmpty().trim('"'))) }
}

// Runs on the main looper, including when launched by WorkManager. The same
// in-memory page can be handed to the activity if a challenge is displayed.
internal class SchoolSignIn(private val app:MateApp,private val create:(Context)->WebView={WebView(it)}){
    private var waiting:WebView?=null
    private var expiry:Job?=null
    @Volatile var interactive=false
    private val alerts=app.getSystemService(NotificationManager::class.java)
    private val alertId=70429
    private val channel="school-auth-v1"

    fun hasChallenge()=waiting!=null
    fun take(context:Context):WebView?{
        expiry?.cancel()
        expiry=null
        alerts.cancel(alertId)
        val result=waiting
        waiting=null
        (result?.context as? MutableContextWrapper)?.baseContext=context
        return result
    }
    fun discard(){take(app)?.let{it.stopLoading();it.destroy()}}

    @SuppressLint("MissingPermission")
    fun notifyUser(){
        runCatching {
            if(!alerts.areNotificationsEnabled())return
            alerts.createNotificationChannel(NotificationChannel(channel,"学校登录验证",NotificationManager.IMPORTANCE_DEFAULT))
            alerts.notify(alertId,NotificationCompat.Builder(app,channel)
                .setSmallIcon(R.drawable.ic_notification).setContentTitle("学校登录需要确认")
                .setContentText("打开理小伴，在校方页面完成验证")
                .setVisibility(NotificationCompat.VISIBILITY_SECRET)
                .setContentIntent(launchIntent(app,alertId,4,"@school"))
                .setAutoCancel(true).build())
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    suspend fun signIn(claim:suspend ()->SchoolGrant?):SignInResult=withContext(Dispatchers.Main.immediate){
        if(interactive || waiting!=null || WebView.getCurrentWebViewPackage()==null)return@withContext SignInResult.STOPPED
        val page=create(MutableContextWrapper(app))
        val outcome=CompletableDeferred<SignInResult>()
        var submitted=false
        var port:WebMessagePort?=null
        var prepared=false
        val ready=CompletableDeferred<Unit>()
        var loaded=false
        try {
            page.settings.apply {
                javaScriptEnabled=true
                domStorageEnabled=true
                allowFileAccess=false
                allowContentAccess=false
                mixedContentMode=WebSettings.MIXED_CONTENT_NEVER_ALLOW
                cacheMode=WebSettings.LOAD_NO_CACHE
            }
            page.isSaveEnabled=false
            page.importantForAutofill=WebView.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            CookieManager.getInstance().setAcceptThirdPartyCookies(page,false)
            page.webViewClient=object:WebViewClient(){
                override fun shouldOverrideUrlLoading(view:WebView,r:WebResourceRequest):Boolean{
                    if(schoolAddress(r.url.toString()))return false
                    if(r.isForMainFrame)outcome.complete(SignInResult.STOPPED)
                    return true
                }
                override fun shouldInterceptRequest(view:WebView,r:WebResourceRequest):WebResourceResponse?{
                    if(schoolAddress(r.url.toString()))return null
                    return WebResourceResponse("text/plain","UTF-8",null)
                }
                override fun onPageStarted(view:WebView,url:String,icon:android.graphics.Bitmap?){
                    loaded=false
                    if(!schoolAddress(url)){view.stopLoading();outcome.complete(SignInResult.STOPPED)}
                }
                override fun onPageFinished(view:WebView,url:String){
                    if(url!=view.url)return
                    if(schoolAddress(url,true))outcome.complete(SignInResult.SIGNED_IN)
                    else if(isLoginForm(url))loaded=true
                    else if(url.startsWith("$AUTH_ORIGIN/tpass/") && submitted)outcome.complete(SignInResult.CHALLENGE_REQUIRED)
                }
                override fun onReceivedError(view:WebView,r:WebResourceRequest,e:WebResourceError){
                    if(r.isForMainFrame)outcome.complete(SignInResult.OFFLINE)
                }
                override fun onReceivedHttpError(view:WebView,r:WebResourceRequest,e:WebResourceResponse){
                    if(r.isForMainFrame)outcome.complete(SignInResult.STOPPED)
                }
            }
            page.loadUrl(OFFICE_LOGIN)
            val result=withTimeoutOrNull(30000){
                while(!outcome.isCompleted && !interactive){
                    delay(300)
                    if(!loaded || !isLoginForm(page.url) || outcome.isCompleted)continue
                    when(page.checkForm(if(prepared)AUTH_PROGRESS else AUTH_STEP)){
                        "rejected"->return@withTimeoutOrNull SignInResult.REJECTED_PASSWORD
                        "verify"->return@withTimeoutOrNull SignInResult.CHALLENGE_REQUIRED
                        "stop"->return@withTimeoutOrNull SignInResult.STOPPED
                        "ready"->{
                            if(prepared || !isLoginForm(page.url) || interactive)return@withTimeoutOrNull SignInResult.STOPPED
                            prepared=true
                            val pair=page.createWebMessageChannel()
                            val local=pair[0]
                            port=local
                            local.setWebMessageCallback(object:WebMessagePort.WebMessageCallback(){
                                override fun onMessage(p:WebMessagePort,m:WebMessage){if(m.data=="ready")ready.complete(Unit)}
                            })
                            page.postWebMessage(WebMessage("mate-school-v1",arrayOf(pair[1])),AUTH_ORIGIN.toUri())
                            withTimeoutOrNull(3000){ready.await()}?:return@withTimeoutOrNull SignInResult.STOPPED
                            if(interactive || !isLoginForm(page.url))return@withTimeoutOrNull SignInResult.STOPPED
                            val grant=claim()?:return@withTimeoutOrNull SignInResult.STOPPED
                            if(interactive || !isLoginForm(page.url))return@withTimeoutOrNull SignInResult.STOPPED
                            submitted=true
                            local.postMessage(WebMessage(JSONArray().put(grant.number).put(grant.password).toString()))
                        }
                    }
                }
                if(interactive)SignInResult.STOPPED else outcome.await()
            }?:SignInResult.STOPPED
            if(result==SignInResult.CHALLENGE_REQUIRED && !interactive && page.url?.startsWith("$AUTH_ORIGIN/tpass/")==true){
                waiting=page
                expiry=app.scope.launch(Dispatchers.Main){
                    delay(5*60_000L)
                    if(waiting===page){waiting=null;page.stopLoading();page.destroy()}
                }
            }
            result
        }finally{
            runCatching{port?.close()}
            if(waiting!==page){page.stopLoading();page.destroy()}
        }
    }
}
