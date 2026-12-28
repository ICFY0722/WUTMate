package cn.wutmate.notify

import android.Manifest
import android.annotation.SuppressLint
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.net.toUri
import androidx.core.content.ContextCompat
import cn.wutmate.*
import cn.wutmate.domain.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

fun Context.canNotify():Boolean = getSystemService(NotificationManager::class.java).areNotificationsEnabled() &&
    (Build.VERSION.SDK_INT<33 || ContextCompat.checkSelfPermission(this,Manifest.permission.POST_NOTIFICATIONS)==PackageManager.PERMISSION_GRANTED)
fun Context.precision():Boolean = Build.VERSION.SDK_INT<31 || getSystemService(AlarmManager::class.java).canScheduleExactAlarms()
fun Context.exempt() = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
fun Context.openSettings(action:String,withPackage:Boolean=false):Boolean = runCatching {
    val launch=Intent(action).putExtra(Settings.EXTRA_APP_PACKAGE,packageName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    if(withPackage)launch.data="package:$packageName".toUri()
    startActivity(launch);true
}.getOrDefault(false)
fun Context.appSettings() = openSettings(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,true)

fun launchIntent(context:Context,code:Int,tab:Int,ref:String=""):PendingIntent =
    PendingIntent.getActivity(context,code,Intent(context,MainActivity::class.java).apply{
        action="cn.wutmate.OPEN"
        flags=Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        putExtra("tab",tab);putExtra("ref",ref)
    }, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

class Notifier(private val app:MateApp) {
    private val alarms=app.getSystemService(AlarmManager::class.java)
    private val nm=app.getSystemService(NotificationManager::class.java)
    private val serial=Mutex()
    private val pending get()=PendingIntent.getBroadcast(app,3401,Intent(app,AlertReceiver::class.java).setAction(TICK),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    fun changed(old:Data,next:Data) {
        if(old.todos===next.todos && old.courses===next.courses && old.messages===next.messages &&
            old.term==next.term && old.reminders==next.reminders && old.options==next.options &&
            old.alarm.snoozed==next.alarm.snoozed && old.alarm.ignored==next.alarm.ignored)return
        val policies=old.reminders.defaults!=next.reminders.defaults || old.reminders.topics!=next.reminders.topics
        if(old.todos!==next.todos || policies) {
            val remaining=next.todos.associateBy { it.id }
            old.todos.filterNot { it.done }.forEach { t->
                val current=remaining[t.id]
                if(current==null || current.done || current.due!=t.due || current.title!=t.title ||
                    current.rule!=t.rule || policies && t.rule==null &&
                    old.reminders.rule(Channel.TASK)!=next.reminders.rule(Channel.TASK))nm.cancel(t.id.hashCode())
            }
        }
        if(old.messages!==next.messages || policies) {
            val available=next.messages.filterNot{it.archived}.associateBy{it.id}
            fun rule(n:Notice,d:Data)=n.rule?:d.reminders.topics[n.info.topic]?:d.reminders.rule(n.channel())
            old.messages.filterNot{it.archived}.forEach { before->
                val current=available[before.id]
                if(current==null || before.channel()!=current.channel() || rule(before,old)!=rule(current,next) ||
                    before.info.deadline!=current.info.deadline)nm.cancel(before.id.hashCode())
            }
        }
        if(old.courses!==next.courses || policies || old.term!=next.term) {
            val courses=next.courses.toHashSet()
            old.courses.forEach{c->
                val type=if(c.exam)Channel.EXAM else Channel.LESSON
                if(c !in courses || old.term!=next.term ||
                    c.rule==null && old.reminders.rule(type)!=next.reminders.rule(type))nm.cancel(c.id.hashCode())
            }
        }
        if(policies)for(type in listOf(Channel.NORMAL,Channel.BRIEF,Channel.TOMORROW)){
            if(old.reminders.rule(type)!=next.reminders.rule(type))nm.cancel(type.name.hashCode())
        }
        if(old.options.lock!=next.options.lock || old.options.hideContent!=next.options.hideContent)nm.cancelAll()
        request()
    }
    fun request(){app.scope.launch { runCatching { sync() }.onFailure { reportFailure() } }}
    private suspend fun reportFailure() {
        runCatching { app.store.update { it.issue("提醒调度失败，请检查后台与通知权限") } }
    }
    suspend fun sync(triggered:Boolean=false) = serial.withLock {
        app.store.update { state->
            val t=now()
            val alerts=state.alerts(t,nearestOnly=true)
            val due=alerts.filter { it.at<=t }
            val future=alerts.firstOrNull{it.at>t}?.at?:0L
            val enabled=app.canNotify()
            var problem=when {
                !enabled ->"通知未开启，请在系统中授权"
                !app.precision()->"当前使用非精确提醒，省电策略可能延迟通知"
                else->""
            }
            try {
                if(future<=0L) alarms.cancel(pending)
                else if(app.precision()){
                    try { alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,future,pending) }
                    catch(_:SecurityException) {
                        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,future,pending)
                        problem="系统未许可精确提醒，已切换为非精确调度"
                    }
                } else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,future,pending)
            } catch(_:RuntimeException) {problem="本次闹钟注册失败，请重新检查权限"}
            val delivered=mutableListOf<Alert>()
            if(enabled) {
                for(group in due.groupBy { it.ref.ifBlank {it.type.name} }.values) {
                    val item=group.maxBy {it.at}
                    if(runCatching { post(state,item) }.getOrDefault(false))delivered+=group
                    else problem="提醒渠道已关闭或铃声无法使用，请检查系统通知设置"
                }
            }
            val next=state.deliveryState(delivered,t,future,problem)
            if(triggered)next.copy(alarm=next.alarm.copy(trigger=t))else next
        }
    }

    private fun action(name:String,a:Alert,id:Int,basis:String):PendingIntent {
        val i=Intent(app,AlertReceiver::class.java).setAction(name)
            .putExtra("ref",a.ref).putExtra("group",a.group).putExtra("channel",a.type.name)
            .putExtra("id",id).putExtra("key",a.key).putExtra("basis",basis)
        return PendingIntent.getBroadcast(app,id,i,PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_CANCEL_CURRENT)
    }

    internal fun dismissGrades(){nm.cancel(GRADES_REF.hashCode())}
    internal fun dismissSchedule(){nm.cancel(OFFICE_REF.hashCode())}
    internal fun dismissAcademic(){dismissSchedule();dismissGrades()}
    internal fun grades(s:Data,batch:GradeUpdate):Boolean{
        val configured=s.reminders.defaults[Channel.IMPORTANT]
        val rule=(configured?:standard(Channel.IMPORTANT).copy(privateText=false)).copy(lock=2)
        return post(s,Alert(GRADES_REF,GRADES_REF,GRADES_REF,batch.at,Channel.IMPORTANT,batch.title,batch.preview(),rule))
    }
    internal fun academic(s:Data,batch:OfficeChanges):Boolean{
        val configured=s.reminders.defaults[Channel.CHANGE]
        val rule=(configured?:standard(Channel.CHANGE).copy(privateText=false)).copy(lock=2)
        return post(s,Alert(OFFICE_REF,OFFICE_REF,OFFICE_REF,batch.at,Channel.CHANGE,batch.title,batch.preview(),rule))
    }

    fun test(s:Data,rule:AlertRule=AlertRule()):Boolean {
        val t=now()
        return post(s,Alert("test","test","",t,Channel.BRIEF,"理小伴提醒测试","已发出测试通知。实际响铃和振动取决于系统设置。",rule))
    }
    @SuppressLint("MissingPermission")
    private fun post(s:Data,a:Alert):Boolean {
        if(!app.canNotify()) return false
        val r=a.rule
        val method=s.delivery(a,now())
        if(method==Sound.OFF)return true
        val vibrate=method==Sound.BOTH||method==Sound.VIBRATE
        val rings=method==Sound.BOTH||method==Sound.RING
        val level=when{
            method==Sound.QUIET || r.importance==2->NotificationManager.IMPORTANCE_LOW
            r.importance==4->NotificationManager.IMPORTANCE_HIGH
            else->NotificationManager.IMPORTANCE_DEFAULT
        }
        val visibility=when(r.lock){1->NotificationCompat.VISIBILITY_PUBLIC;2->NotificationCompat.VISIBILITY_SECRET;else->NotificationCompat.VISIBILITY_PRIVATE}
        val sound=if(rings)r.tone.takeIf{it.startsWith("content://")}?.let(Uri::parse)?:RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION) else null
        // Notification channels are immutable after creation. Reuse the channel for the same sound policy.
        val office=a.key==OFFICE_REF || a.key==GRADES_REF
        val label=when(a.key){GRADES_REF->"成绩更新";OFFICE_REF->"课表和考试变动";else->a.type.label}
        val prefix=when(a.key){GRADES_REF->"mate.grades.";OFFICE_REF->"mate.office.";else->"mate.${a.type.name}."}
        val channel=prefix+listOf(method.name,level,sound?.toString(),r.vibration,visibility).hashCode().toUInt().toString(16)
        if(nm.getNotificationChannel(channel)==null) {
            val nc=NotificationChannel(channel,"$label · ${method.label}",level).apply {
                description="理小伴的${label}提醒"
                lockscreenVisibility=visibility
                setSound(sound,AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION).build())
                if(vibrate)vibrationPattern=when(r.vibration) {
                    1->longArrayOf(0,120,90,120)
                    2->longArrayOf(0,380,110,220)
                    else->longArrayOf(0,240)
                }
                enableVibration(vibrate)
            }
            nm.createNotificationChannel(nc)
        }
        if(nm.getNotificationChannel(channel)?.importance==NotificationManager.IMPORTANCE_NONE)return false
        val conceal=r.privateText||s.options.lock||s.options.hideContent
        val tab=if(office)4 else when(a.type) {
            Channel.TASK->3
            Channel.EXAM,Channel.LESSON->1
            Channel.BRIEF,Channel.TOMORROW->0
            else->2
        }
        val id=if(a.key=="test")811 else a.ref.ifBlank{a.type.name}.hashCode()
        val title=if(conceal)"理小伴 · $label"else a.title
        val content=if(conceal)"打开应用查看详情"else a.detail
        val builder=NotificationCompat.Builder(app,channel)
            .setSmallIcon(R.drawable.ic_notification).setContentTitle(title).setContentText(if(office)content.replace('\n',' ') else content)
            .setStyle(NotificationCompat.BigTextStyle().bigText(content))
            .setVisibility(when{
                r.lock==2->NotificationCompat.VISIBILITY_SECRET
                !conceal && r.lock==1->NotificationCompat.VISIBILITY_PUBLIC
                else->NotificationCompat.VISIBILITY_PRIVATE
            })
            .setAutoCancel(true).setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setContentIntent(launchIntent(app,id,tab,a.ref))
        if(!office && a.key!="test") {
            val basis=s.snoozeBasis(a.ref,a.type)
            builder.addAction(0,"稍后 ${s.reminders.snooze} 分钟",action(LATER,a,id,basis))
            if(a.task && !s.options.lock)builder.addAction(0,"完成",action(DONE,a,id,basis))
            builder.addAction(0,"忽略",action(IGNORE,a,id,basis))
        }
        nm.notify(id,builder.build())
        return true
    }

    suspend fun handle(i:Intent) {
        if(i.action in setOf(LATER,DONE,IGNORE)){
            val ref=i.getStringExtra("ref").orEmpty()
            val group=i.getStringExtra("group")?:return
            val channel=Channel.valueOf(i.getStringExtra("channel")?:return)
            val key=i.getStringExtra("key")?:return
            val basis=i.getStringExtra("basis")?:return
            app.store.update { s->
                if(!s.acceptAction(ref,channel,key,group,basis))return@update s
                nm.cancel(i.getIntExtra("id",0))
                val t=now()
                val task=s.todos.find{it.id==ref && !it.done}
                val notice=s.messages.find{it.id==ref}
                val course=s.courses.find{it.id==ref}
                when(i.action) {
                    DONE -> if(channel==Channel.TASK && task!=null && !s.options.lock && (group.startsWith("t:$ref:${task.due}@") || group.startsWith("daily:$ref@") || group.startsWith("z:")))s.todo(task.toggle(t))else s
                    LATER -> s.snooze(Alert(key,group,ref,t,channel,task?.title?:course?.name?:notice?.info?.headline?:channel.label,
                        "稍后提醒 · 打开理小伴查看详情",s.ruleFor(ref,channel),task!=null),t)
                    else->s.copy(alarm=s.alarm.ignore(group,key,t))
                }
            }
        }
        sync(i.action==TICK)
    }

    companion object {
        internal const val GRADES_REF="@office-grades"
        internal const val OFFICE_REF="@office-changes"
        const val TICK="cn.wutmate.ALARM"
        const val DONE="cn.wutmate.COMPLETE"
        const val LATER="cn.wutmate.SNOOZE"
        const val IGNORE="cn.wutmate.IGNORE"
    }
}
class AlertReceiver:BroadcastReceiver() {
    override fun onReceive(context:Context,intent:Intent) {
        when(intent.action){
            Intent.ACTION_BOOT_COMPLETED,Intent.ACTION_MY_PACKAGE_REPLACED,Intent.ACTION_TIME_CHANGED,Intent.ACTION_TIMEZONE_CHANGED,
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED,
            Notifier.DONE,Notifier.IGNORE,Notifier.LATER,Notifier.TICK->Unit
            else->return
        }
        val pending=goAsync()
        val app=context.mate
        app.scope.launch {
            try {
                if(intent.action==Intent.ACTION_BOOT_COMPLETED || intent.action==Intent.ACTION_MY_PACKAGE_REPLACED)
                    runCatching{cn.wutmate.sources.Jobs.enqueueRestore(app,intent.action==Intent.ACTION_BOOT_COMPLETED)}
                app.notifier.handle(intent)
                cn.wutmate.widgets.Widgets.request(app)
            }
            catch(_:Exception){ runCatching { app.store.update{it.issue("提醒处理未成功，等待重新调度")} } }
            finally {pending.finish()}
        }
    }
}
