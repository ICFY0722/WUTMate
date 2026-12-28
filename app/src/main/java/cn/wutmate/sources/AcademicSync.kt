package cn.wutmate.sources

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.webkit.CookieManager
import android.webkit.WebStorage
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.NetworkType
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkerParameters
import cn.wutmate.MateApp
import cn.wutmate.data.Vault
import cn.wutmate.domain.*
import cn.wutmate.io.readCancellable
import cn.wutmate.mate
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

/** Uses only this app's WebView cookie store, scoped to the HTTPS request URL.
 * No exported cookies, form inspection, password storage or automatic redirects. */
private class PersonalOffice(private val jar:CookieManager,private val app:MateApp,private val oneTap:Boolean) {
    private var student=""
    private var term=""
    private var portal:OfficePortal?=null
    private val http=OkHttpClient.Builder().callTimeout(16,TimeUnit.SECONDS).followRedirects(false)
        .followSslRedirects(false).retryOnConnectionFailure(false).build()
    suspend fun recover():Boolean=passiveOfficeSession {url->
        // The cookie store supplies only cookies matching this exact school URL.
        // Never forward an authentication-host header to the academic service.
        val cookies=jar.getCookie(url)
        if(url==PASSIVE_LOGIN && cookies.isNullOrBlank())return@passiveOfficeSession GatewayStep(401)
        val request=Request.Builder().url(url).header("Cache-Control","no-store")
        if(!cookies.isNullOrBlank())request.header("Cookie",cookies)
        http.newCall(request.build()).readCancellable{res->
            if(res.code in 200..399)res.headers("Set-Cookie").forEach{jar.setCookie(url,it)}
            GatewayStep(res.code,res.header("Location"))
        }
    }
    suspend fun read(api:OfficeApi,fields:Map<String,String>):JsonObject {
        if(api==OfficeApi.SELF){
            val response=direct(api,fields)
            val current=response["datas"] as? JsonObject
            student=(current?.get("userId") as? JsonPrimitive)?.content.orEmpty().trim()
            term=((current?.get("welcomeInfo") as? JsonObject)?.get("xnxqdm") as? JsonPrimitive)?.content.orEmpty().trim()
            portal=null
            return response
        }
        if(api==OfficeApi.GRADES || "pageNumber" in fields || student.isEmpty() || term.isEmpty())return direct(api,fields)
        suspend fun compatible():JsonObject {
            if(app.academic.school.interactive)throw OfficeExpired()
            val page=portal?:OfficePortal(app,oneTap).also{portal=it}
            return page.read(api,term,student)
        }
        fun valid(data:JsonObject):Boolean{
            val obj=data["datas"] as? JsonObject
            return when(api){
                OfficeApi.LESSONS,OfficeApi.TERM->{
                    val key=if(api==OfficeApi.TERM)"cxxljc" else "cxxskcb"
                    val rows=(obj?.get(key) as? JsonObject)?.get("rows") as? JsonArray
                    rows!=null && (api!=OfficeApi.TERM || rows.isNotEmpty())
                }
                OfficeApi.EXAMS->data.examLists()!=null
                else->true
            }
        }
        // Keep working JSON endpoints. If a module needs browser initialization,
        // retry it once in its own official application under the same identity.
        suspend fun primary()=if(oneTap)compatible() else direct(api,fields)
        val firstError=try{
            val result=primary()
            if(valid(result))return result
            OfficeProblem("教务未返回所需列表")
        }catch(e:CancellationException){throw e}
        catch(e:OtherStudent){throw e}
        catch(e:Exception){e}
        try{
            val result=if(oneTap)direct(api,fields) else compatible()
            if(valid(result))return result
            throw OfficeProblem("教务未返回所需列表")
        }catch(e:CancellationException){throw e}
        catch(e:OtherStudent){throw e}
        catch(e:Exception){
            if(e is OfficeExpired && firstError is OfficeExpired)throw e
            throw OfficeProblem(listOf(officeReason(firstError),officeReason(e)).distinct().joinToString("，"))
        }
    }

    private suspend fun direct(api:OfficeApi,fields:Map<String,String>):JsonObject{
        val url=api.url
        val session=jar.getCookie(url)?.takeIf{it.isNotBlank()}?:throw OfficeExpired()
        val req=Request.Builder().url(url).header("Cookie",session)
            .header("Accept","application/json").header("Cache-Control","no-store")
            .header("X-Requested-With","XMLHttpRequest")
            .header("Referer",if(api==OfficeApi.EXAMS)"https://$OFFICE_HOST$EXAM_PATH?forceCas=1" else OFFICE_HOME)
        if(api!=OfficeApi.SELF)req.header("Origin","https://$OFFICE_HOST")
        if(api==OfficeApi.SELF)req.header("Fetch-Api","true")
        else req.post(FormBody.Builder().apply{fields.forEach{(k,v)->add(k,v)}}.build())
        return http.newCall(req.build()).readCancellable {response->
            if(response.code==401 || response.isRedirect)throw OfficeExpired()
            if(!response.isSuccessful)throw OfficeProblem("教务接口返回 HTTP ${response.code}")
            val body=response.body?:throw IOException()
            if(body.contentType()?.subtype=="html")throw OfficeExpired()
            require(body.contentLength()<=1_500_000 && !body.source().request(1_500_001))
            val text=body.string().trimStart()
            if(text.startsWith("<"))throw OfficeExpired()
            require(text.startsWith("{"))
            val obj=Json.parseToJsonElement(text).jsonObject
            response.headers("Set-Cookie").forEach {jar.setCookie(url,it)}
            obj
        }
    }
}

class AcademicSync(private val app:MateApp) {
    private val gate=Mutex()
    private val vault=Vault(app)
    internal val school=SchoolSignIn(app)
    private val enrolled=MutableStateFlow(false)
    val passwordEnabled=enrolled.asStateFlow()
    private fun grant():SchoolGrant?=vault.read(GRANT_KEY).takeIf{it.isNotEmpty()}?.let{
        Json.decodeFromString<SchoolGrant>(it)
    }
    private fun saveGrant(value:SchoolGrant?){
        if(value==null)vault.erase(GRANT_KEY)
        else vault.set(GRANT_KEY,Json.encodeToString(SchoolGrant.serializer(),value))
        enrolled.value=value!=null
    }
    suspend fun password(number:String,secret:String)=withContext(Dispatchers.IO){
        gate.withLock{
            ensureLoaded()
            val old=current.value
            val value=SchoolGrant(number.trim(),secret)
            require(old.mayEnroll() && value.matches(old)){"请使用与当前教务账号一致的学号，并检查密码格式"}
            withContext(Dispatchers.Main.immediate){school.discard()}
            saveGrant(value)
            if(old.expired){
                persist(old.copy(issue=LEGACY_EXPIRED,attempt=0,lastRecoveryAttempt=0))
                schedule(current.value)
            }
        }
    }
    suspend fun forgetPassword()=withContext(Dispatchers.IO){
        gate.withLock{
            saveGrant(null)
            withContext(Dispatchers.Main.immediate){school.discard()}
        }
    }

    private val current=MutableStateFlow(AcademicSnapshot())
    val state=current.asStateFlow()
    private var loaded=false
    private val task="personal-office-v1"
    private val initial=CATCH_UP
    private var observer:ConnectivityManager.NetworkCallback?=null
    // The OS can start this process solely to deliver a network event. Keep the
    // receiver alive only until WorkManager has committed the request.
    internal suspend fun networkAvailable(checkRoute:Boolean=false)=withContext(Dispatchers.IO){
        val started=android.os.SystemClock.elapsedRealtime()
        while(!gate.tryLock()){
            if(android.os.SystemClock.elapsedRealtime()-started>=2000L)return@withContext
            delay(50)
        }
        try{
            ensureLoaded()
            val s=current.value
            if(!s.periodicAllowed()){
                SchoolNetworkReceiver.listen(app,false)
                return@withContext
            }
            if(checkRoute){
                val cm=app.getSystemService(ConnectivityManager::class.java)
                val network=cm.activeNetwork?:return@withContext
                val caps=cm.getNetworkCapabilities(network)?:return@withContext
                if(!caps.campusTransport() || !caps.usableForSchool())return@withContext
                if(s.lastSchoolRoute==network.networkHandle && !s.waitingForNetwork)return@withContext
            }
            val work=OneTimeWorkRequestBuilder<AcademicWorker>()
                .addTag(ARRIVAL)
                .setInitialDelay(s.arrivalDelayMs(now()),TimeUnit.MILLISECONDS)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL,30,TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(app).enqueueUniqueWork(ARRIVAL,ExistingWorkPolicy.KEEP,work)
                .result.get(5,TimeUnit.SECONDS)
        }catch(e:CancellationException){throw e}
        catch(_:Exception){ /* The periodic and live network observers remain available. */ }
        finally{gate.unlock()}
    }

    internal suspend fun renewNetworkListener()=withContext(Dispatchers.IO){
        gate.withLock{
            ensureLoaded()
            runCatching{SchoolNetworkReceiver.listen(app,current.value.periodicAllowed(),renew=true)}
        }
    }

    // Some systems retire the PendingIntent listener shortly after delivery.
    // A token can still exist then. Re-arm after the old delivery has drained.
    private fun rearmOffline(){
        app.scope.launch{
            delay(6500L)
            val cm=app.getSystemService(ConnectivityManager::class.java)
            if(cm.activeNetwork?.let(cm::getNetworkCapabilities)?.campusTransport()!=true)
                renewNetworkListener()
        }
    }

    private fun observeRoute(enabled:Boolean){
        val cm=app.getSystemService(ConnectivityManager::class.java)
        if(!enabled){
            observer?.let{runCatching{cm.unregisterNetworkCallback(it)}}
            observer=null
        }else if(observer==null){
            val callback=object:ConnectivityManager.NetworkCallback(){
                private var last:Network?=null
                override fun onCapabilitiesChanged(network:Network,caps:NetworkCapabilities){
                    if(!caps.usableForSchool() || !caps.campusTransport()){last=null;return}
                    if(last!=network){
                        last=network
                        catchUp(arrival=true)
                        app.scope.launch{networkAvailable(checkRoute=true)}
                    }
                }
                override fun onLost(network:Network){
                    if(last==network)last=null
                    rearmOffline()
                }
            }
            runCatching{cm.registerDefaultNetworkCallback(callback)}.onSuccess{observer=callback}
        }
    }
    fun catchUp(arrival:Boolean=false){
        val s=current.value
        if(!s.periodicAllowed())return
        app.scope.launch{
            val data=runCatching{app.store.load()}.getOrNull()
            val gap=data!=null && s.needsCalendarRepair(data)
            val delay=s.nextCheckDelay(now(),arrival,gap)
            if(delay>0 && (!arrival && !gap || delay>5*MINUTE))return@launch
            if(current.value!==s)return@launch
            val work=OneTimeWorkRequestBuilder<AcademicWorker>().setInitialDelay(delay+3000L,TimeUnit.MILLISECONDS).build()
            WorkManager.getInstance(app).enqueueUniqueWork(initial,ExistingWorkPolicy.KEEP,work)
        }
    }
    // Independent of the default-route observer: WorkManager can resume a
    // network-constrained retry even after Android reclaims this process.
    private fun scheduleRetry(s:AcademicSnapshot,fromRetry:Boolean=false){
        val wm=WorkManager.getInstance(app)
        if(!s.retryAllowed()){
            if(!fromRetry)wm.cancelUniqueWork(RETRY)
            return
        }
        if(fromRetry)return // The running worker owns its next backoff.
        val wait=s.nextCheckDelay(now(),arrival=true)
        val work=OneTimeWorkRequestBuilder<AcademicWorker>()
            .addTag(RETRY)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setInitialDelay(wait+3000L,TimeUnit.MILLISECONDS)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL,10,TimeUnit.MINUTES)
            .build()
        wm.enqueueUniqueWork(RETRY,ExistingWorkPolicy.KEEP,work)
    }

    private fun schedule(value:AcademicSnapshot,fromRetry:Boolean=false) {
        val wm=WorkManager.getInstance(app)
        scheduleRetry(value,fromRetry)
        observeRoute(value.periodicAllowed())
        runCatching{SchoolNetworkReceiver.listen(app,value.periodicAllowed())}
        if(!value.periodicAllowed()){
            wm.cancelUniqueWork(task)
            wm.cancelUniqueWork(initial)
            wm.cancelUniqueWork(ARRIVAL)
            wm.cancelUniqueWork(WATCH)
            return
        }
        // System-scheduled fallback if the process was already dead on disconnect.
        // Only a different connection can trigger a read, not each 15-minute tick.
        val constraints=Constraints.Builder()
            .setRequiredNetworkRequest(SchoolNetworkReceiver.request(),NetworkType.CONNECTED).build()
        val watch=PeriodicWorkRequestBuilder<AcademicWorker>(15,TimeUnit.MINUTES)
            .setConstraints(constraints).addTag(WATCH).build()
        wm.enqueueUniquePeriodicWork(WATCH,ExistingPeriodicWorkPolicy.KEEP,watch)
        val repeat=PeriodicWorkRequestBuilder<AcademicWorker>(3,TimeUnit.HOURS)
            .setInitialDelay(20,TimeUnit.MINUTES).build()
        wm.enqueueUniquePeriodicWork(task,ExistingPeriodicWorkPolicy.KEEP,repeat)
    }
    private fun ensureLoaded(){
        if(loaded)return
        current.value=runCatching {
            vault.read(STORE_KEY).takeIf{it.isNotBlank()}?.let{Json.decodeFromString<AcademicSnapshot>(it)}?:AcademicSnapshot()
        }.getOrElse{AcademicSnapshot(expired=true,issue="本机授权不可用，请清除后再登录")}
        enrolled.value=vault.contains(GRANT_KEY)
        loaded=true
    }
    suspend fun start()=withContext(Dispatchers.IO){
        gate.withLock{
            loaded=false
            ensureLoaded()
            val saved=current.value
            if(saved.linked && saved.auto && saved.timetableRevision<4)
                persist(saved.copy(lastCalendarCheck=0,timetableRevision=4,retryRound=0))
            schedule(current.value)
            if(current.value.periodicAllowed())rearmOffline()
            catchUp()
        }
    }
    private fun persist(s:AcademicSnapshot) {
        vault.set(STORE_KEY,Json.encodeToString(AcademicSnapshot.serializer(),s))
        current.value=s
    }
    suspend fun automatic(enable:Boolean)=withContext(Dispatchers.IO){
        gate.withLock {
            ensureLoaded()
            val old=current.value
            require(old.linked && (!enable || !old.expired))
            persist(old.copy(auto=enable,retryRound=0,waitingForNetwork=false,lastCalendarCheck=if(enable)0 else old.lastCalendarCheck))
            schedule(current.value)
            if(enable)catchUp()
        }
    }

    suspend fun gradeAlerts(enable:Boolean)=withContext(Dispatchers.IO){
        gate.withLock{
            ensureLoaded()
            require(current.value.linked)
            persist(current.value.copy(gradeAlerts=enable))
            if(!enable)app.notifier.dismissGrades()
        }
    }

    suspend fun changeAlerts(enable:Boolean)=withContext(Dispatchers.IO){
        gate.withLock{
            ensureLoaded()
            require(current.value.linked)
            persist(current.value.copy(changeAlerts=enable))
            if(!enable)app.notifier.dismissSchedule()
        }
    }

    suspend fun recovery(enable:Boolean)=withContext(Dispatchers.IO){
        gate.withLock{
            ensureLoaded()
            val old=current.value
            require(old.linked)
            if(!enable){
                saveGrant(null)
                withContext(Dispatchers.Main.immediate){school.discard()}
            }
            persist(old.copy(recover=enable))
            schedule(current.value)
        }
    }

    suspend fun refresh(login:Boolean=false,background:Boolean=false,continued:Boolean=false,oneTap:Boolean=false,retry:Boolean=false,arrival:Boolean=false):String=withContext(Dispatchers.IO){
        gate.withLock {
            ensureLoaded()
            val old=current.value
            if(!login && (!old.linked || old.expired && !old.canRecover()))return@withLock "请先登录学校账号"
            if(!login && school.interactive)return@withLock "请先完成学校验证"
            val at=now()
            val cm=app.getSystemService(ConnectivityManager::class.java)
            val active=cm.activeNetwork
            val route=active?.let(cm::getNetworkCapabilities)
            if(background){
                if(!old.auto || retry && !old.retryAllowed())return@withLock "暂未到同步时间"
                if(arrival && (route?.campusTransport()!=true || !route.usableForSchool()))
                    return@withLock WAITING_ROUTE
                val delay=if(arrival)old.arrivalCooldown(at)
                    else old.nextCheckDelay(at,retry || route?.campusTransport()==true,old.needsCalendarRepair(app.store.load()))
                if(delay>0 && old.lastCalendarCheck>0 && at-old.lastCalendarCheck in 0 until 30*MINUTE)
                    return@withLock "暂未到同步时间"
            }
            if(route?.usableForSchool()!=true){
                if(old.periodicAllowed()){
                    val waiting=old.copy(waitingForNetwork=true)
                    if(!old.waitingForNetwork)persist(waiting)
                    scheduleRetry(waiting,retry)
                }
                return@withLock "请先连接可用网络，必要时连接校园网"
            }
            val slots=app.store.load().term.slots
            var verified=false
            var signIn:SignInResult?=null
            var claimed=false
            val fresh=try {
                val jar=withContext(Dispatchers.Main.immediate){CookieManager.getInstance()}
                val client=PersonalOffice(jar,app,oneTap || login || old.auto)
                val result=withTimeoutOrNull(125_000){
                    try {
                        old.readWithRecovery(slots,at,login,client::read,client::recover)
                    } catch(e:OfficeExpired){
                        // A single missing grant never triggers a password submission.
                        if(login || !old.canRecover() || !enrolled.value || school.interactive ||
                            old.lastRecoveryAttempt>0 && at-old.lastRecoveryAttempt in 0 until 5*MINUTE)throw e
                        if(grant()?.allowed(old)!=true)throw e
                        signIn=school.signIn{
                            withContext(Dispatchers.IO){
                                val value=grant()?.takeIf{it.allowed(old)}?:return@withContext null
                                // Persist the one-attempt latch BEFORE sending anything to the page.
                                saveGrant(value.submitted())
                                claimed=true
                                value
                            }
                        }
                        if(signIn==SignInResult.OFFLINE && !claimed)throw IOException()
                        if(signIn!=SignInResult.SIGNED_IN)throw e
                        old.readOffice(slots,at,client::read).copy(lastRecoveryAttempt=at,lastRecovered=at)
                    }
                }
                    ?:throw IOException()
                verified=true
                result
            }catch(e:CancellationException){throw e}
            catch(_:OfficeExpired){
                val issue=when(signIn){
                    SignInResult.CHALLENGE_REQUIRED->CHALLENGE
                    SignInResult.REJECTED_PASSWORD->{saveGrant(null);REJECTED}
                    else->if(enrolled.value)INTERRUPTED else VERIFY_REQUIRED
                }
                old.copy(expired=true,attempt=at,issue=issue)
            }
            catch(_:OtherStudent){saveGrant(null);old.copy(expired=true,attempt=at,issue="账号或学期已变化，请先退出并清除旧账号")}
            catch(_:Exception){
                if(claimed)old.copy(expired=true,attempt=at,issue=INTERRUPTED)
                else if(old.expired && old.canRecover() && !login)old.copy(attempt=at)
                else old.copy(expired=old.expired || login,attempt=at,issue="暂时未能核对教务账号，请检查校园网和登录状态")
            }
            currentCoroutineContext().ensureActive()
            val checked=fresh.copy(timetableRevision=4,auto=fresh.auto || login && verified,lastCalendarCheck=at,
                lastSchoolRoute=active?.takeIf{route.campusTransport()}?.networkHandle?:0L,
                waitingForNetwork=false,retryRound=when{
                    login || old.term!=fresh.term || !old.hasCalendarBacklog()->0
                    retry->(old.retryRound+1).coerceAtMost(MAX_CALENDAR_RETRIES)
                    else->old.retryRound
                })
            val merged=if(verified && checked.canWriteCalendar(oneTap)){
                try{commitCalendar(old,checked,slots,oneTap)}
                catch(e:CancellationException){throw e}
                catch(e:Exception){
                    val reason=when(e.message){
                        "节次已变化，请重新同步"->"同步期间作息已变化，请重新同步"
                        "课表记录过多，请先整理旧课次"->"本机日程超过 4000 条，请先整理旧课次"
                        else->"教务已查询，日程未写入，请核对作息和剩余空间后刷新"
                    }
                    checked.copy(calendarWriteFailed=true,issue=listOf(checked.issue,reason).filter{it.isNotEmpty()}.joinToString("\n"))
                }
            }else checked
            val next=when{
                verified->publishCalendar(old,merged,oneTap)
                merged.linked && !merged.expired && (merged.auto || oneTap)->{
                    val failure=merged.copy(queryFailures=mapOf("教务" to "无法核对本次身份，请检查校园网和登录状态后重试"))
                    publishCalendar(old,failure,oneTap)
                }
                else->merged.also(::persist)
            }
            if(verified && (claimed || login && continued && old.issue==CHALLENGE)){
                grant()?.takeIf{it.pending && it.matches(next)}?.let{saveGrant(it.verified())}
            }else if(verified && enrolled.value && grant()?.pending==true){
                // A later unrelated manual sign-in must not re-arm a failed password.
                saveGrant(null)
            }
            if(!verified && next.expired && !login && (signIn!=null || enrolled.value))school.notifyUser()
            schedule(next,retry)
            if(next.calendarAt==at && verified)
                return@withLock listOf(next.calendarSummary,next.issue).filter{it.isNotBlank()}.joinToString("\n")
            next.issue.ifBlank{if(next.lastRecovered==at)"已自动恢复登录并同步教务" else "已更新本科教务数据"}
        }
    }
    // Persist the comparison baseline before posting. Repeated reads, app restarts
    // and a disabled notification channel must not replay an old change.
    internal suspend fun publishCalendar(old:AcademicSnapshot,merged:AcademicSnapshot,explicit:Boolean=false):AcademicSnapshot{
        val recorded=merged.recordChanges(old,app.store.load()).recordImportResult(old,explicit).recordGrades(old)
        val next=if(recorded.retryRound!=0 && !recorded.hasCalendarBacklog())recorded.copy(retryRound=0) else recorded
        persist(next)
        val scores=next.gradeHistory.firstOrNull()
        if(next.gradeAlerts && scores!=null && scores!=old.gradeHistory.firstOrNull()){
            runCatching{app.notifier.grades(app.store.load(),scores)}
                .onFailure{if(it is CancellationException)throw it}
        }
        val batch=next.changes.firstOrNull()
        if(next.changeAlerts && batch!=null && batch!=old.changes.firstOrNull()){
            runCatching{app.notifier.academic(app.store.load(),batch)}
                .onFailure{if(it is CancellationException)throw it}
        }
        return next
    }

    internal suspend fun commitCalendar(old:AcademicSnapshot,checked:AcademicSnapshot,slots:List<Period>,explicit:Boolean):AcademicSnapshot{
        var state=checked
        app.store.update{d->
            require(d.term.slots==slots){"节次已变化，请重新同步"}
            val result=checked.mergeCalendar(old,d,explicit)
            state=result.state
            result.data
        }
        return state
    }

    suspend fun apply(s:AcademicSnapshot,preview:Data,exam:Boolean,ids:Set<String>)=withContext(Dispatchers.IO){
        gate.withLock{
            require(s==current.value){"教务数据已更新，请重新核对"}
            app.store.update{it.acceptAcademic(preview,s,exam,ids)}
        }
    }

    suspend fun clear()=withContext(Dispatchers.IO+NonCancellable){
        gate.withLock {
            saveGrant(null)
            withContext(Dispatchers.Main.immediate){school.discard()}
            app.notifier.dismissAcademic()
            vault.erase(STORE_KEY)
            loaded=true
            current.value=AcademicSnapshot()
            schedule(current.value)
            if(android.webkit.WebView.getCurrentWebViewPackage()!=null)clearBrowser()
        }
    }
    internal suspend fun clearBrowser()=withContext(Dispatchers.Main.immediate){
        val jar=CookieManager.getInstance()
        suspendCancellableCoroutine<Unit>{cont->jar.removeAllCookies{if(cont.isActive)cont.resume(Unit)}}
        WebStorage.getInstance().deleteAllData()
        withContext(Dispatchers.IO){jar.flush()}
    }
    internal companion object {
        const val STORE_KEY="academic-snapshot-v1"
        const val RETRY="personal-office-retry-v1"
        const val CATCH_UP="personal-office-catchup"
        const val ARRIVAL="personal-office-network-v1"
        const val WATCH="personal-office-route-v1"
        const val WAITING_ROUTE="等待校园网完成连接"
    }
}

class AcademicWorker(context:Context,params:WorkerParameters):CoroutineWorker(context,params){
    override suspend fun doWork():Result=try{
        val sync=applicationContext.mate.academic
        val retry=AcademicSync.RETRY in tags
        val arrival=AcademicSync.ARRIVAL in tags
        if(AcademicSync.WATCH in tags){
            sync.networkAvailable(checkRoute=true)
            Result.success()
        }else{
            val outcome=sync.refresh(background=true,retry=retry,arrival=arrival)
            when{
                arrival && outcome==AcademicSync.WAITING_ROUTE && runAttemptCount<3->Result.retry()
                retry && sync.state.value.retryAllowed() && runAttemptCount+1<MAX_CALENDAR_RETRIES->Result.retry()
                else->Result.success()
            }
        }
    }catch(e:CancellationException){throw e}
    catch(_:Exception){if(runAttemptCount<1)Result.retry()else Result.failure()}
}
