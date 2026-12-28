package cn.wutmate.sources

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import cn.wutmate.MateApp
import cn.wutmate.ai.lanGranted
import cn.wutmate.io.readCancellable
import cn.wutmate.domain.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit
import java.io.IOException
import javax.net.ssl.SSLException

private fun Context.defaultRoute():NetworkCapabilities? {
    val manager=getSystemService(ConnectivityManager::class.java)
    return manager.activeNetwork?.let(manager::getNetworkCapabilities)
}
internal fun NetworkCapabilities.campusTransport()=
    hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ||
        hasTransport(NetworkCapabilities.TRANSPORT_VPN)

internal fun NetworkCapabilities.usableForSchool()=
    hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_RESTRICTED) &&
        !hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL) &&
        (hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) || campusTransport())


/** Read-only. No cookies, redirects, user identifiers, JS, credentials or certificate overrides. */
class CampusWeb(private val page:CampusPage):CampusSource {
    override val id=page.feed().id
    override val coverage=if(page.localOnly)"校园网内无需登录的栏目" else "学校公开栏目"
    override suspend fun fetch(previous:Feed)=batch(previous).items
    suspend fun batch(previous:Feed,pending:List<String> = emptyList(),active:suspend ()->Unit={}):CampusBatch = withContext(Dispatchers.IO) {
        CampusReader(page){target->
            require(page in campusPages && page.mayRead(target)){"此网站未列入允许范围"}
            active()
            val req=Request.Builder().url(target).header("User-Agent","WUTMatePersonal/1.1 (Android personal campus reader)")
                .header("Accept","text/html,application/xhtml+xml").build()
            client.newCall(req).readCancellable { response->
                require(response.isSuccessful) {
                    when(response.code){
                        401,403->"需要身份或网络授权，未继续访问"
                        429->"网站暂时限制访问，请稍后再试"
                        in 300..399->"网站要求跳转或认证，未读取跳转页"
                        else->"栏目暂不可用，请稍后重试"
                    }
                }
                val body=response.body?:throw IOException()
                require(body.contentType()?.subtype in setOf("html","xhtml+xml")){"未收到可识别的网页"}
                require(body.contentLength()<=1_800_000 && !body.source().request(1_800_001)){"页面过大，已停止读取"}
                body.string()
            }
        }.read(previous,pending=pending)
    }
    companion object {
        private val client=OkHttpClient.Builder().followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
            .connectTimeout(7,TimeUnit.SECONDS).callTimeout(13,TimeUnit.SECONDS).build()
    }
}

data class SyncReport(val checked:Int,val passed:Int) {
    fun describe()=when{
        checked==0->"没有需要同步的栏目"
        checked==passed->"已同步 $passed 个栏目"
        else->"成功 $passed 个，另有 ${checked-passed} 个待重试"
    }
}

object CampusSync {
    private val locks=(campusPages.map{it.host}+MAIL_ID).distinct().associateWith{Mutex()}
    private val budget=Semaphore(3)
    private class Changed:Exception()
    private data class Outcome(val status:String,val success:Boolean,val checked:Boolean=true)

    suspend fun sync(app:MateApp,id:String):String=runFeed(app,id,true,false).status

    internal suspend fun onArrival(app:MateApp,subscription:String) {
        runFeed(app,intranetPage.feed().id,false,true,subscription)
    }

    private suspend fun runFeed(app:MateApp,id:String,force:Boolean,networkChanged:Boolean,arrival:String?=null):Outcome=withContext(Dispatchers.IO) {
        val page=campusPages.firstOrNull{"web:"+it.id==id}
        val lock=locks[page?.host?:id]?:return@withContext Outcome("不支持的栏目",false,false)
        val since=now()
        lock.withLock {
            val state=app.store.load()
            val previous=state.feeds.find{it.id==id && it.enabled}?:return@withLock Outcome("请先启用这个来源",false,false)
            if(arrival!=null){
                val route=app.defaultRoute()
                // Recheck after the host lock: normal sync may already have completed
                // or the subscription may have been replaced during the delay.
                if(arrival!=previous.subscriptionId || !app.lanGranted() || route==null ||
                    !route.usableForSchool() || !route.campusTransport() ||
                    previous.lastAttempt in (now()-2*MINUTE+1)..now())
                    return@withLock Outcome("本轮无需重复读取校内栏目",true,false)
            }else if(!force && !previous.readyAt(now(),state.capture.webHours,networkChanged))
                return@withLock Outcome("暂未到同步时间",true,false)
            if(force && previous.lastAttempt>since && previous.lastAttempt<=now())
                return@withLock Outcome(previous.failure.ifBlank{previous.report},previous.failure.isBlank())
            val local=page?.localOnly==true
            val handle=if(local)app.getSystemService(ConnectivityManager::class.java).activeNetwork?.networkHandle?:0L else 0L
            val pending=page?.let{state.pendingQuotes(it,now())}.orEmpty()
            val grants=if(local && pending.isNotEmpty())state.webFeeds().filter{it.detailed}.map{it.id}.toSet() else emptySet()
            suspend fun checkGrant() {
                currentCoroutineContext().ensureActive()
                val active=app.store.load()
                if(previous !in active.feeds)throw Changed()
                if(grants.isNotEmpty() && !active.webFeeds().filter{it.detailed}.map{it.id}.containsAll(grants))throw Changed()
                if(page!=null){
                    val route=app.defaultRoute()
                    require(route!=null && route.usableForSchool()){"请先连接网络并完成网络认证"}
                    if(!local)return
                    require(route.campusTransport()){"等待校园网，连上校园无线网络后会重试"}
                    require(app.lanGranted()){"请先授权本地网络，以便访问校内网站"}
                }
            }
            try {
                val batch=budget.withPermit {
                    checkGrant()
                    if(page!=null) CampusWeb(page).batch(previous,pending){ checkGrant() }
                    else CampusBatch(CampusMail(app).fetch(previous))
                }
                checkGrant()
                val data=app.store.update {s->
                    if(previous !in s.feeds)throw Changed()
                    s.applySync(previous.copy(lastCampusRoute=handle),batch,now())
                }
                Outcome(data.feeds.first{it.id==id}.report,true)
            }catch(e:CancellationException){throw e}
            catch(_:Changed){Outcome("设置已修改，本次结果已丢弃",false,false)}
            catch(e:Exception){
                val why=when{
                    e is SSLException->"无法验证服务器证书，连接已停止"
                    e is IllegalArgumentException->e.message?.takeIf{it.matches(Regex("[一-龥，。]{2,65}"))}?:"响应与预期不符，请核对配置"
                    local->"暂时无法访问综合信息网，等校园网可用后重试"
                    e is java.net.SocketTimeoutException->"连接超时，请检查网络"
                    e is IOException->"未能连接服务器，请检查网络或稍后重试"
                    else->"同步未完成，请检查配置与网络"
                }
                app.store.update {s->
                    if(previous !in s.feeds)s else {
                        val failed=s.feed(previous.copy(lastAttempt=now(),failure=why,lastCampusRoute=handle))
                        if(previous.failure==why || local)failed else failed.issue("${previous.title} · $why")
                    }
                }
                Outcome(why,false)
            }
        }
    }

    private suspend fun runAll(app:MateApp,ids:List<String>,force:Boolean,networkChanged:Boolean):SyncReport=coroutineScope {
        val (campus,others)=ids.distinct().partition{it==intranetPage.feed().id}
        val public=others.map{id->async{runFeed(app,id,force,networkChanged)}}.awaitAll()
        // Feed the intranet reader the public titles from this very round, including on first use.
        val outcomes=(public+campus.map{runFeed(app,it,force,networkChanged)}).filter{it.checked}
        SyncReport(outcomes.size,outcomes.count{it.success})
    }
    suspend fun refreshWeb(app:MateApp)=runAll(app,app.store.load().webFeeds().map{it.id},true,false)
    suspend fun refreshDue(app:MateApp,networkChanged:Boolean=false):SyncReport {
        val state=app.store.load()
        val route=app.defaultRoute()?:return SyncReport(0,0)
        if(!route.usableForSchool())return SyncReport(0,0)
        val internet=route.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        val verified=route.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        val ids=state.feeds.filter{feed->
            feed.readyAt(now(),state.capture.webHours,networkChanged) && when(feed.type){
                "web"->internet || feed.id==intranetPage.feed().id
                "mail"->internet && verified
                else->false
            }
        }.map{it.id}
        return runAll(app,ids,false,networkChanged)
    }
}
