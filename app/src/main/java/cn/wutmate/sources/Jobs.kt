package cn.wutmate.sources

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import androidx.work.*
import cn.wutmate.MateApp
import cn.wutmate.ai.Analyzer
import cn.wutmate.ai.lanGranted
import cn.wutmate.domain.arrivalDelay
import cn.wutmate.domain.intranetPage
import cn.wutmate.domain.Data
import cn.wutmate.domain.Mode
import cn.wutmate.domain.Operation
import cn.wutmate.domain.prune
import cn.wutmate.domain.route
import cn.wutmate.domain.readyAt
import cn.wutmate.domain.now
import cn.wutmate.mate
import kotlinx.coroutines.*
import java.util.concurrent.TimeUnit

private fun Data.activeFeeds()=feeds.filter{it.type in setOf("web","mail")&&it.enabled}.associate{it.id to it.detailed}
private fun Data.engineReady():Boolean {
    if(!ai.autoAnalyze)return false
    val target=runCatching { ai.route(Operation.EXTRACT,true) }.getOrNull()?:return false
    return if(target==Mode.REMOTE) ai.api.model.isNotBlank()
    else ai.models.any{it.id==ai.active&&it.status=="已就绪"}
}
private fun Data.needsReview()=engineReady() && messages.any{it.analysisPending&&!it.archived&&it.attempts<3}

object Jobs {
    private const val NETWORK="campus-titles-v1"
    private const val CATCHUP="campus-reconnect-v1"
    internal const val ARRIVAL="campus-arrival-v1"
    private var observer:ConnectivityManager.NetworkCallback?=null
    private const val BATCH="message-review-v1"
    private const val DAILY="local-maintenance-v1"
    fun start(app:MateApp,d:Data) {
        val maintenance=PeriodicWorkRequestBuilder<Maintenance>(12,TimeUnit.HOURS)
            .setInitialDelay(10,TimeUnit.HOURS).build()
        WorkManager.getInstance(app).enqueueUniquePeriodicWork(DAILY,ExistingPeriodicWorkPolicy.KEEP,maintenance)
        subscribe(app,d)
        IwutBridge.schedule(app)
        review(app,d)
    }
    fun changed(app:MateApp,old:Data,d:Data) {
        if(old.iwut.grant!=d.iwut.grant)app.scope.launch {runCatching{IwutBridge.schedule(app)}}
        val network=old.capture.webHours!=d.capture.webHours ||
            old.feeds!==d.feeds && old.activeFeeds()!=d.activeFeeds()
        val config=old.ai!=d.ai && old.ai.copy(lastRun=d.ai.lastRun)!=d.ai
        val queue=old.messages!==d.messages && d.needsReview()
        if(!network&&!config&&!queue)return
        app.scope.launch {
            runCatching {
                val current=app.store.load()
                if(network)subscribe(app,current,true)
                if(config||queue)review(app,current,config)
            }.onFailure{app.store.update{it.issue("后台任务未能注册，请稍后重新进入应用")}}
        }
    }
    @Synchronized private fun subscribe(app:MateApp,initial:Data,changed:Boolean=false) {
        val d=app.store.state.value?:initial
        val wm=WorkManager.getInstance(app)
        val manager=app.getSystemService(ConnectivityManager::class.java)
        val web=d.feeds.any{it.type=="web" && it.enabled}
        if(!intranetPage.at(d).enabled)wm.cancelUniqueWork(ARRIVAL)
        if(!web){
            observer?.let{runCatching{manager.unregisterNetworkCallback(it)}}
            observer=null
            wm.cancelUniqueWork(CATCHUP)
        }
        if(d.activeFeeds().isEmpty()){wm.cancelUniqueWork(NETWORK);return}
        // An intranet route can work while Android's external validation endpoint is
        // unreachable. For opted-in school feeds check the actual default route in the worker.
        val constraint=Constraints.Builder().apply {
            if(!web)setRequiredNetworkType(NetworkType.CONNECTED)
        }.build()
        // This is a due-time check. Successful sources keep their full interval.
        val minutes=if(web)30L else d.capture.webHours.coerceIn(1,48)*60L
        val repeat=PeriodicWorkRequestBuilder<SyncWorker>(minutes,TimeUnit.MINUTES)
            .setConstraints(constraint).setInitialDelay(5,TimeUnit.MINUTES).build()
        wm.enqueueUniquePeriodicWork(NETWORK,ExistingPeriodicWorkPolicy.UPDATE,repeat)
        if(web && observer==null){
            val callback=object:ConnectivityManager.NetworkCallback(){
                private var initialNetwork=manager.activeNetwork
                private var usable:Network?=null
                private var local=false
                override fun onCapabilitiesChanged(network:Network,caps:NetworkCapabilities) {
                    if(!caps.usableForSchool()){
                        initialNetwork=null
                        usable=null
                        local=false
                        return
                    }
                    val eligible=caps.campusTransport()
                    if(eligible && (usable!=network || !local)){
                        enqueueArrival(app,initialNetwork!=network)
                    }
                    initialNetwork=null
                    local=eligible
                    if(usable!=network){usable=network;enqueueDue(app,true)}
                }
                override fun onLost(network:Network){
                    if(initialNetwork==network)initialNetwork=null
                    if(usable==network){usable=null;local=false}
                }
            }
            runCatching{manager.registerDefaultNetworkCallback(callback)}.onSuccess{observer=callback}
        }
        if(web && changed)enqueueDue(app,false)
    }
    private fun enqueueArrival(app:MateApp,changedRoute:Boolean) {
        val d=app.store.state.value?:return
        if(!app.lanGranted())return
        scheduleArrival(app,intranetPage.at(d),changedRoute)
    }
    internal fun scheduleArrival(app:MateApp,feed:cn.wutmate.domain.Feed,changedRoute:Boolean) {
        val delay=feed.arrivalDelay(now(),changedRoute)?:return
        val request=OneTimeWorkRequestBuilder<SyncWorker>()
            .setInputData(workDataOf("arrival" to feed.subscriptionId))
            .setInitialDelay(delay,TimeUnit.MILLISECONDS).build()
        WorkManager.getInstance(app).enqueueUniqueWork(ARRIVAL,ExistingWorkPolicy.KEEP,request)
    }
    fun enqueueDue(app:MateApp,connect:Boolean) {
        val d=app.store.state.value?:return
        if(d.feeds.none{it.type=="web" && it.readyAt(now(),d.capture.webHours,connect)})return
        val request=OneTimeWorkRequestBuilder<SyncWorker>()
            .setInputData(workDataOf("connected" to connect))
            .setInitialDelay(if(connect)8 else 0,TimeUnit.SECONDS).build()
        WorkManager.getInstance(app).enqueueUniqueWork(CATCHUP,ExistingWorkPolicy.KEEP,request)
    }
    fun review(app:MateApp,d:Data,changed:Boolean=false) {
        val wm=WorkManager.getInstance(app)
        if(!d.needsReview()){if(changed)wm.cancelUniqueWork(BATCH);return}
        val constraint=Constraints.Builder().setRequiresCharging(d.ai.charging).setRequiresBatteryNotLow(d.ai.pauseLow)
        if(d.ai.route(Operation.EXTRACT,true)==Mode.REMOTE)constraint.setRequiredNetworkType(NetworkType.CONNECTED)
        val work=OneTimeWorkRequestBuilder<ReviewWorker>().setConstraints(constraint.build())
            .setInitialDelay(45,TimeUnit.SECONDS).setBackoffCriteria(BackoffPolicy.LINEAR,5,TimeUnit.MINUTES).build()
        wm.enqueueUniqueWork(BATCH,if(changed)ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP,work)
    }
}
class SyncWorker(context:Context,params:WorkerParameters):CoroutineWorker(context,params) {
    override suspend fun doWork():Result=try {
        val arrival=inputData.getString("arrival")
        if(arrival!=null)CampusSync.onArrival(applicationContext.mate,arrival)
        else CampusSync.refreshDue(applicationContext.mate,inputData.getBoolean("connected",false))
        Result.success()
    }catch(e:CancellationException){throw e}
    catch(_:Exception){if(runAttemptCount<2)Result.retry()else Result.failure()}
}
class ReviewWorker(context:Context,params:WorkerParameters):CoroutineWorker(context,params){
    override suspend fun doWork():Result {
        val app=applicationContext.mate
        val power=app.getSystemService(PowerManager::class.java)
        val battery=app.getSystemService(BatteryManager::class.java)
        val data=app.store.load()
        if(!data.needsReview())return Result.success()
        val limit=listOf(1,3,5)[data.ai.power]
        val pending=data.messages.filter { it.analysisPending&&!it.archived&&it.attempts<3 }.sortedBy{it.attempts}.take(limit)
        for(n in pending){
            currentCoroutineContext().ensureActive()
            val d=app.store.load()
            if(!d.engineReady())return Result.success()
            val percent=battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            if((d.ai.charging&&!battery.isCharging) || (!battery.isCharging&&d.ai.pauseLow && percent in 0..20) ||
                Build.VERSION.SDK_INT>=29&&power.currentThermalStatus>=PowerManager.THERMAL_STATUS_MODERATE)return Result.retry()
            Analyzer.run(app,n.id,true)
        }
        return if(app.store.load().needsReview())Result.retry()else Result.success()
    }
}
class Maintenance(context:Context,params:WorkerParameters):CoroutineWorker(context,params) {
    override suspend fun doWork():Result {
        val app=applicationContext.mate
        return try{
            val d=app.store.update{it.prune()}
            app.notifier.sync()
            Jobs.review(app,d)
            Result.success()
        }catch(e:CancellationException){throw e}
        catch(_:Exception){if(runAttemptCount<2)Result.retry()else Result.failure()}
    }
}
