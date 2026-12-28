package cn.wutmate.sources

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Instances
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import cn.wutmate.MateApp
import cn.wutmate.domain.*
import cn.wutmate.mate
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.TimeUnit

fun Context.canReadSchedule()=ContextCompat.checkSelfPermission(this,Manifest.permission.READ_CALENDAR)==PackageManager.PERMISSION_GRANTED

/** Query only the local account and calendar created by the upstream Android app. No account enumeration. */
internal object IwutReader {
    fun read(context:Context,from:Long,prior:IwutState):IwutState {
        if(!context.canReadSchedule())throw SecurityException()
        val resolver=context.contentResolver
        val select="${Calendars.NAME}=? AND ${Calendars.ACCOUNT_TYPE}=? AND ${Calendars.ACCOUNT_NAME}=? AND ${Calendars.OWNER_ACCOUNT}=?"
        val args=arrayOf(IWUT_CALENDAR, CalendarContract.ACCOUNT_TYPE_LOCAL,IWUT_ACCOUNT,IWUT_ACCOUNT)
        val id=resolver.query(Calendars.CONTENT_URI,arrayOf(Calendars._ID),select,args,null)?.use{rows->
            require(rows.moveToFirst()){"未找到专用日历，请在掌上吾理中开启本机日历同步"}
            val result=rows.getLong(0)
            require(!rows.moveToNext()){"检测到多份专用日历，请在掌上吾理中核对"}
            result
        }?:throw IllegalArgumentException("系统日历暂时不可用")
        val uri=Instances.CONTENT_URI.buildUpon().apply {
            ContentUris.appendId(this,time(from,0))
            ContentUris.appendId(this,time(from+IWUT_SPAN,0))
        }.build()
        val projection=arrayOf(Instances.TITLE,Instances.EVENT_LOCATION,Instances.DESCRIPTION,Instances.BEGIN,Instances.END)
        val rows=linkedMapOf<String,Course>()
        var skipped=0
        val where="${Instances.CALENDAR_ID}=? AND ${Instances.ALL_DAY}=0 "+
            "AND (${Instances.STATUS} IS NULL OR ${Instances.STATUS}!=?) AND ${Instances.BEGIN}>=? AND ${Instances.BEGIN}<?"
        val range=arrayOf(id.toString(),Instances.STATUS_CANCELED.toString(),time(from,0).toString(),time(from+IWUT_SPAN,0).toString())
        resolver.query(uri,projection,where,range,"${Instances.BEGIN} ASC")?.use{cursor->
            require(cursor.count<=IWUT_LIMIT){"课次数量超出安全范围，未更新预览"}
            while(cursor.moveToNext()){
                val item=iwutCourse(cursor.getString(0).orEmpty(),cursor.getString(1).orEmpty(),cursor.getString(2).orEmpty(),
                    cursor.getLong(3),cursor.getLong(4),from)
                if(item==null)skipped++ else rows[item.id]=item
            }
        }?:throw IllegalArgumentException("系统日历未返回课表")
        val at=now()
        return prior.copy(lastAttempt=at,lastOk=at,failure="",from=from,entries=rows.values.toList(),skipped=skipped)
    }
}

object IwutBridge {
    private const val JOB="iwut-local-calendar-v1"
    private const val ON_CHANGE="iwut-local-changes-v1"
    private val mutex=Mutex()
    @Synchronized fun schedule(app:MateApp) {
        val wm=WorkManager.getInstance(app)
        if(app.store.state.value?.iwut?.enabled!=true){
            wm.cancelUniqueWork(JOB)
            wm.cancelUniqueWork(ON_CHANGE)
            return
        }
        val repeat=PeriodicWorkRequestBuilder<IwutWorker>(1,TimeUnit.HOURS).build()
        wm.enqueueUniquePeriodicWork(JOB,ExistingPeriodicWorkPolicy.KEEP,repeat)
        refreshIfDue(app)
    }
    fun refreshIfDue(app:MateApp) {
        val source=app.store.state.value?.iwut?:return
        if(!source.enabled)return
        if(!app.canReadSchedule()){
            app.scope.launch {
                app.store.update {s->
                    if(s.iwut.grant==source.grant && !app.canReadSchedule())s.copy(iwut=revokedCalendar()) else s
                }
            }
            return
        }
        if(!source.due(now()))return
        WorkManager.getInstance(app).enqueueUniqueWork(ON_CHANGE,ExistingWorkPolicy.KEEP,OneTimeWorkRequestBuilder<IwutWorker>().build())
    }

    suspend fun refresh(app:MateApp,force:Boolean=false):String=withContext(Dispatchers.IO) {
        mutex.withLock {
            val current=app.store.load().iwut
            if(!current.enabled)return@withLock "自动读取已关闭"
            if(!force && app.canReadSchedule() && !current.due(now()))return@withLock current.status()
            val denied=revokedCalendar()
            val next=try {
                IwutReader.read(app,today(),current)
            }catch(e:CancellationException){throw e}
            catch(_:SecurityException){denied}
            catch(e:Exception) {
                val why=e.message?.takeIf{e is IllegalArgumentException && it.matches(Regex("[一-龥，]{1,64}"))}
                current.copy(lastAttempt=now(),failure=why?:"未能读取专用日历，已保留现有课表",entries=emptyList())
            }
            ensureActive()
            val data=app.store.update {s->
                if(s.iwut.grant!=current.grant)s
                else s.copy(iwut=if(app.canReadSchedule())next else denied)
            }
            data.iwut.status()
        }
    }
}

class IwutWorker(context:Context,params:WorkerParameters):CoroutineWorker(context,params) {
    override suspend fun doWork():Result=try {
        IwutBridge.refresh(applicationContext.mate)
        Result.success()
    }catch(e:CancellationException){throw e}
    catch(_:Exception){if(runAttemptCount<2)Result.retry()else Result.failure()}
}
