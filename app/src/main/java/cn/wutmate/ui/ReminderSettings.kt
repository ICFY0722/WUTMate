package cn.wutmate.ui

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.*
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import cn.wutmate.R
import cn.wutmate.domain.*
import kotlinx.coroutines.*


import android.Manifest
import android.app.Activity
import android.app.ActivityManager
import android.content.Intent
import android.media.Ringtone
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.IntentCompat
import cn.wutmate.notify.*

private val alertIcons=listOf(R.drawable.ic_book_open,R.drawable.ic_graduation_cap,R.drawable.ic_list_checks,R.drawable.ic_calendar_clock,
    R.drawable.ic_bell_ring,R.drawable.ic_inbox,R.drawable.ic_sunrise,R.drawable.ic_moon)
@Composable fun RemindersScreen(u:Hub) {
    val d=u.d
    val ctx=LocalContext.current
    val status=if(!ctx.canNotify())"未授权通知" else if(!ctx.precision())"提醒可能延迟" else "已授权精确提醒"
    PageList("消息与提醒",u::back,actions={IconTap(R.drawable.ic_settings,"系统通知设置"){
        if(!ctx.openSettings(Settings.ACTION_APP_NOTIFICATION_SETTINGS))ctx.appSettings()
    }}) {
        item {
            Sheet(pad=0) {
                MenuItem(R.drawable.ic_activity,"提醒诊断",status,if(!ctx.canNotify()||!ctx.precision())colors.tertiary else colors.secondary){u.open(Dest.STATUS)}
                Div()
                MenuItem(R.drawable.ic_moon,"智能免打扰","上课、考试、午休、睡眠和自定义时段"){u.open(Dest.QUIET)}
            }
        }
        item { Heading("分类提醒") }
        item {
            Sheet(pad=0) {
                Channel.entries.forEachIndexed { i,c->
                    if(i>0)Div()
                    val rule=d.reminders.rule(c)
                    MenuItem(alertIcons[i],c.label,rule.describe(),if(rule.sound==Sound.OFF)muted else colors.primary){u.open(Dest.ALERT,"default:"+c.name)}
                }
            }
        }
        item { Heading("按消息类型覆盖") }
        item { Note("单条日程或消息的设置优先，其次是消息类型，最后使用分类提醒。关闭提醒不会删除原文。") }
        item {
            Sheet(pad=0) {
                Topic.entries.forEachIndexed { i,t->
                    if(i>0)Div()
                    MenuItem(0,t.label,d.reminders.topics[t]?.describe()?:"跟随分类"){u.open(Dest.ALERT,"topic:"+t.name)}
                }
            }
        }
        item {
            FormBlock("稍后提醒"){
                Choices(listOf(5,10,15,30,60).map{"$it 分钟"},listOf(5,10,15,30,60).indexOf(d.reminders.snooze)){
                    val m=listOf(5,10,15,30,60)[it]
                    u.change { s->s.copy(reminders=s.reminders.copy(snooze=m)) }
                }
            }
        }
    }
}

private fun Data.changeRule(key:String,v:AlertRule?):Data {
    val id=key.substringAfter(':')
    return when(key.substringBefore(':')) {
        "t"->copy(todos=todos.map{if(it.id==id)it.copy(rule=v)else it})
        "n"->copy(messages=messages.map{if(it.id==id)it.copy(rule=v)else it})
        "c"->copy(courses=courses.map{if(it.id==id)it.copy(rule=v)else it})
        "topic"->{
            val topic=Topic.valueOf(id)
            copy(reminders=reminders.copy(topics=if(v==null)reminders.topics-topic else reminders.topics+(topic to v)))
        }
        else->{
            val type=Channel.valueOf(id)
            copy(reminders=reminders.copy(defaults=if(v==null)reminders.defaults-type else reminders.defaults+(type to v)))
        }
    }
}

@Composable fun AlertEditor(u:Hub,r:Route) {
    val d=u.d
    val type=r.id.substringBefore(':')
    val id=r.id.substringAfter(':')
    val category=when(type) {
        "default"->Channel.valueOf(id)
        "c"->if(d.courses.find{it.id==id}?.exam==true)Channel.EXAM else Channel.LESSON
        "n"->d.messages.find{it.id==id}?.channel()?:Channel.NORMAL
        "topic"->when(Topic.valueOf(id)) {
            Topic.CHANGE->Channel.CHANGE
            Topic.EXAM,Topic.URGENT,Topic.IMPORTANT->Channel.IMPORTANT
            else->Channel.NORMAL
        }
        else->Channel.TASK
    }
    val daily=type=="default" && category in listOf(Channel.NORMAL,Channel.TOMORROW,Channel.BRIEF)
    val title=when(type) {
        "default"->category.label
        "topic"->Topic.valueOf(id).label
        "c"->"此日程的提醒"
        "t"->"此待办的提醒"
        else->"此消息的提醒"
    }
    val start=if(type=="topic")d.reminders.topics[Topic.valueOf(id)]?:d.reminders.rule(category) else d.ruleFor(id,category)
    var rule by saved(start)
    var offset by rememberSaveable { mutableStateOf("") }
    var unit by rememberSaveable { mutableIntStateOf(0) }
    var clock by rememberSaveable { mutableIntStateOf(480) }
    var date by rememberSaveable { mutableLongStateOf(u.day) }
    var err by rememberSaveable { mutableStateOf("") }
    var every by rememberSaveable {mutableStateOf(start.every.toString())}
    var repeats by rememberSaveable {mutableStateOf(start.repeats.toString())}
    fun save(){
        val v=rule.copy(every=every.toIntOrNull()?:0,repeats=repeats.toIntOrNull()?:-1)
        err=when {
            !v.ok()->"请检查时间，最多设置 16 个时间、12 次重复，间隔为 1 至 10080 分钟"
            v.sound!=Sound.OFF && v.clocks.isEmpty() && v.early.isEmpty() && v.instants.isEmpty() && !v.immediate ->"请设置至少一个提醒时间，或选择关闭提醒"
            else->""
        }
        if(err.isEmpty())u.save("已更新提醒"){it.changeRule(r.id,v)}
        else u.toast(err)
    }
    Form(title,u::back,{LinkButton("保存",onClick=::save)}) {
        FormBlock("通知方式") {
            Choices(Sound.entries.map{it.label},rule.sound.ordinal){rule=rule.copy(sound=Sound.entries[it])}
            if(rule.sound!=Sound.OFF) {
                Lead("通知重要程度")
                Choices(listOf("低","默认","高"),rule.importance-2){rule=rule.copy(importance=it+2)}
                if(rule.importance==2)Note("系统低重要程度渠道可能不响铃。")
                Lead("锁屏显示")
                Choices(listOf("隐藏详情","显示详情","完全隐藏"),rule.lock){rule=rule.copy(lock=it)}
                Toggle("通知只显示类别",rule.privateText,"解锁后也不显示标题和正文。"){rule=rule.copy(privateText=it)}
            }
        }
        if(rule.sound!=Sound.OFF) {
            if(rule.sound in setOf(Sound.BOTH,Sound.RING)) Tone(rule){rule=it}
            if(rule.sound in setOf(Sound.BOTH,Sound.VIBRATE)) FormBlock("振动节奏"){
                Choices(listOf("单次","短促两次","先长后短"),rule.vibration){rule=rule.copy(vibration=it)}
            }
            FormBlock("何时提醒") {
                if(!daily && category !in setOf(Channel.EXAM,Channel.LESSON) || type=="n" || type=="topic"){
                    Toggle("收到后立即提醒",rule.immediate,"按收到消息或创建待办的时间计算。"){rule=rule.copy(immediate=it)}
                }
                if(!daily) {
                    Lead("提前时间")
                    Note("按上课、考试或明确的截止时间倒推。点选已有时间可移除。")
                    Wrap {
                        (rule.early+listOf(0,10,30,60,120,180,1440,4320)).distinct().sorted().forEach{n->
                            Choice(if(n==0)"到点" else durationLabel(n*MINUTE),n in rule.early){
                                rule=rule.copy(early=if(n in rule.early)rule.early-n else (rule.early+n).sortedDescending())
                            }
                        }
                    }
                    Field("提前数值",offset,number=true,max=6){offset=it}
                    Choices(listOf("分钟","小时","天"),unit){unit=it}
                    Action("加入提前时间",R.drawable.ic_plus,secondary=true){
                        val m=(offset.toIntOrNull()?:-1)*listOf(1,60,1440)[unit]
                        if(m in 0..525600){rule=rule.copy(early=(rule.early+m).distinct().sortedDescending());offset=""}
                        else u.toast("提前时间应在一年内")
                    }
                    Div()
                }
                Lead(if(daily)"每日固定时刻"else "固定时刻")
                Note(if(daily)"点选已添加的时刻可移除。" else "课程或待办按对应日期提醒。无截止日期的任务每日提醒，普通消息按收到日期。")
                Wrap { rule.clocks.sorted().forEach{t->Choice(clock(t)+"  ×",true){rule=rule.copy(clocks=rule.clocks-t)}} }
                TimeButton("选择时刻",clock){clock=it}
                Action("加入固定时刻",R.drawable.ic_plus,secondary=true){rule=rule.copy(clocks=(rule.clocks+clock).distinct())}
                if(type in setOf("c","n","t")) {
                    Div()
                    Lead("指定日期与时间")
                    rule.instants.sorted().forEach { at->Row(verticalAlignment=Alignment.CenterVertically) {
                        Body(timestamp(at),Modifier.weight(1f));IconTap(R.drawable.ic_x,"移除时间"){rule=rule.copy(instants=rule.instants-at)}
                    }}
                    CalendarButton("指定日期",date){date=it}
                    TimeButton("指定时刻",clock){clock=it}
                    Action("加入指定时间",R.drawable.ic_plus,secondary=true){
                        val t=time(date,clock)
                        if(t>now())rule=rule.copy(instants=(rule.instants+t).distinct()) else u.toast("请选择未来的时间")
                    }
                }
            }
            FormBlock("重复提醒") {
                Field("间隔分钟数",every,number=true,max=5){every=it}
                Field("最多再提醒几次",repeats,number=true,max=2,hint="填 0 表示不重复，最多 12 次。"){repeats=it}
                Note("一键忽略可结束本轮重复。其他独立提醒时间继续生效。")
            }
        }
        if(err.isNotBlank())Body(err,color=colors.error)
        Action("保存提醒",R.drawable.ic_check,Modifier.fillMaxWidth(),click=::save)
        Action(if(type=="default")"恢复默认值" else "恢复跟随分类",modifier=Modifier.fillMaxWidth(),secondary=true){
            u.confirm("恢复提醒设置","此页的单独配置会被清除。","恢复"){u.save(){it.changeRule(r.id,null)}}
        }
    }
}
@Composable private fun Tone(v:AlertRule,change:(AlertRule)->Unit) {
    val ctx=LocalContext.current
    var player by remember { mutableStateOf<Ringtone?>(null) }
    DisposableEffect(Unit){onDispose{player?.stop()}}
    fun apply(uri:Uri?) {
        if(uri!=null && uri.scheme!="content")return
        player?.stop()
        val name=uri?.let { runCatching { RingtoneManager.getRingtone(ctx,it)?.getTitle(ctx) }.getOrNull() }
        change(v.copy(tone=uri?.toString().orEmpty(),toneLabel=name?:if(uri==null)"系统默认"else "自选音频"))
    }
    val system=rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()){res->
        if(res.resultCode==Activity.RESULT_OK)res.data?.let { apply(IntentCompat.getParcelableExtra(it,RingtoneManager.EXTRA_RINGTONE_PICKED_URI,Uri::class.java)) }
    }
    val local=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->
        if(uri!=null)runCatching {
            ctx.contentResolver.takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION)
            apply(uri)
        }.onFailure { android.widget.Toast.makeText(ctx,"无法持久读取该文件，请换个音频",android.widget.Toast.LENGTH_SHORT).show() }
    }
    FormBlock("铃声") {
        Body(v.toneLabel)
        Wrap {
            Action("系统铃声",secondary=true){
                runCatching {system.launch(Intent(RingtoneManager.ACTION_RINGTONE_PICKER)
                    .putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE,RingtoneManager.TYPE_NOTIFICATION)
                    .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT,false)
                    .putExtra(RingtoneManager.EXTRA_RINGTONE_TITLE,"选择通知铃声"))}.onFailure{ctx.openSettings(Settings.ACTION_SOUND_SETTINGS)}
            }
            Action("本地音频",secondary=true){local.openSystem(ctx,arrayOf("audio/*"))}
            LinkButton("恢复默认"){apply(null)}
        }
        Wrap {
            Action("试听",R.drawable.ic_play,secondary=true){
                player?.stop()
                val uri=v.tone.takeIf{it.isNotBlank()}?.let(Uri::parse)?:RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
                player=runCatching {RingtoneManager.getRingtone(ctx,uri)?.also {it.play()} }.getOrNull()
                if(player==null) android.widget.Toast.makeText(ctx,"铃声不可用",android.widget.Toast.LENGTH_SHORT).show()
            }
            if(player!=null)LinkButton("停止试听"){player?.stop();player=null}
            LinkButton("系统音量"){ctx.openSettings(Settings.ACTION_SOUND_SETTINGS)}
        }
        Note("试听使用系统音量。通知渠道音量和系统免打扰由手机控制。")
    }
}
@Composable fun QuietSettings(u:Hub) {
    var v by saved(u.d.reminders)
    var window by remember { mutableStateOf<QuietWindow?>(null) }
    Form("智能免打扰",u::back,{LinkButton("保存"){u.save(){it.copy(reminders=v)}}}){
        FormBlock("静音规则"){
            Toggle("上课期间",v.inClass){v=v.copy(inClass=it)}
            Toggle("考试期间",v.inExam){v=v.copy(inExam=it)}
            Toggle("允许重要提醒",v.exception,"重要通知、调课和考试提醒可例外，仍遵循系统免打扰。"){v=v.copy(exception=it)}
            Lead("免打扰期间")
            Choices(listOf("静默通知","仅振动"),if(v.gentle==Sound.VIBRATE)1 else 0){v=v.copy(gentle=if(it==1)Sound.VIBRATE else Sound.QUIET)}
        }
        FormBlock("静音时段"){
            v.windows.forEach { w->
                Toggle(w.title,w.enabled,"${clock(w.start)}–${clock(w.end)}  "+w.days.sorted().joinToString("、"){weekdayNames[it-1]}){
                    v=v.copy(windows=v.windows.map{item->if(item.id==w.id)item.copy(enabled=it)else item})
                }
                Wrap {
                    LinkButton("编辑时段"){window=w}
                    LinkButton("删除",colors.error){u.confirm("移除时段",w.title,"移除"){v=v.copy(windows=v.windows-w)}}
                }
                Div()
            }
            Action("新建时段",R.drawable.ic_plus,secondary=true){window=QuietWindow(title="自定义",start=720,end=810)}
        }
        window?.let { w->
            FormBlock("编辑时段"){
                Field("名称",w.title,max=30){window=w.copy(title=it)}
                Row(horizontalArrangement=gap){
                    TimeButton("开始",w.start,Modifier.weight(1f)){window=w.copy(start=it)}
                    TimeButton("结束",w.end,Modifier.weight(1f)){window=w.copy(end=it)}
                }
                Note("选择开始日。结束时间早于开始时会跨到次日。")
                Wrap{ (1..7).forEach { i->Choice("周"+weekdayNames[i-1],i in w.days){window=w.copy(days=if(i in w.days)w.days-i else w.days+i)} } }
                Action("应用时段",enabled=w.start!=w.end&&w.days.isNotEmpty()&&w.title.isNotBlank()){
                    v=v.copy(windows=v.windows.filterNot{it.id==w.id}+w);window=null
                }
            }
        }
        Action("保存免打扰规则",R.drawable.ic_check,Modifier.fillMaxWidth(),enabled=window==null){u.save(){it.copy(reminders=v)}}
    }
}
@Composable fun Status(u:Hub) {
    val ctx=LocalContext.current
    val d=u.d
    val enabled=ctx.canNotify()
    val precise=ctx.precision()
    val power=ctx.getSystemService(PowerManager::class.java)
    val restricted=ctx.getSystemService(ActivityManager::class.java).isBackgroundRestricted
    val permission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){ granted->
        u.tick=now();u.app.notifier.request()
        if(!granted)u.toast("通知未授权，可从系统设置开启")
    }
    Form("提醒与后台诊断",u::back) {
        FormBlock("提醒状态"){
            Lead(if(enabled)"允许通知"else "通知未开启",color=if(enabled)colors.secondary else colors.error)
            Body(if(precise)"可以安排精确闹钟" else "未获精确闹钟权限，提醒会降级为非精确模式，可能延迟。")
            Note("下次计划  ${timestamp(d.alarm.next)}\n上次闹钟触发  ${timestamp(d.alarm.trigger)}\n上次发出提醒  ${timestamp(d.alarm.last)}")
            if(d.alarm.problem.isNotBlank())Note(d.alarm.problem,color=colors.tertiary)
            if(!enabled&&Build.VERSION.SDK_INT>=33) {
                Note("只用于发送课程、考试、待办和消息提醒。")
                Action("申请通知权限",R.drawable.ic_bell){permission.openSystem(ctx,Manifest.permission.POST_NOTIFICATIONS)}
            }
            if(!precise)Action("允许闹钟和提醒",R.drawable.ic_alarm_clock){
                if(!ctx.openSettings(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,true))ctx.appSettings()
            }
            Wrap {
                Action("发测试通知",R.drawable.ic_bell_ring,secondary=true,enabled=enabled) {
                    u.work {
                        val ok=withContext(Dispatchers.IO){runCatching { u.app.notifier.test(d) }.getOrDefault(false)}
                        u.toast(if(ok)"已提交通知，请检查通知栏"else "请检查通知渠道")
                    }
                }
                LinkButton("重新调度"){u.work {u.app.notifier.sync();u.toast("已检查后续提醒")}}
            }
        }
        Sheet(pad=0) {
            MenuItem(R.drawable.ic_settings,"通知渠道与音量","已创建渠道的具体行为由系统设置决定。"){if(!ctx.openSettings(Settings.ACTION_APP_NOTIFICATION_SETTINGS))ctx.appSettings()}
            MenuItem(R.drawable.ic_battery_medium,"后台与省电","${if(restricted)"后台受限" else "未检测到后台限制"} · ${if(ctx.exempt())"电池优化豁免"else "受电池优化管理"} · ${if(power.isPowerSaveMode)"省电中"else "非省电模式"}"){
                if(!ctx.openSettings(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))ctx.appSettings()
            }
            MenuItem(R.drawable.ic_smartphone,"打开应用详情","${Build.MANUFACTURER} ${Build.MODEL} · 安卓 ${Build.VERSION.RELEASE}"){ctx.appSettings()}
        }
        FormBlock("一加手机建议"){
            Body("在应用详情中允许通知和后台活动。若系统提供自启动、关联启动或耗电管理，请检查理小伴对应项目。不同系统版本名称可能变化。")
            Body("锁屏后安排一次短时提醒，再重启测试。强行停止、系统省电和通知渠道限制都可能阻止或延迟送达。考试等关键安排建议另设系统闹钟。")
        }
    }
}
