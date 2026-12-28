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

import java.time.YearMonth
import androidx.compose.runtime.saveable.Saver
import kotlinx.serialization.encodeToString

@Composable inline fun <reified T:Any> saved(value:T):MutableState<T> =
    rememberSaveable(stateSaver=Saver(save={codec.encodeToString(it)},restore={codec.decodeFromString<T>(it)})) { mutableStateOf(value) }

@Composable fun courseInk(n:Int):Color = if(dark)listOf(0xFF94C0FF,0xFF69D9C8,0xFFFFBC80,0xFFFFA4AC,0xFF92D5FF,0xFFB9DC8D,0xFFDBBEFF,0xFFC5CDD9)
    .let { Color(it[n.mod(it.size)]) } else listOf(0xFF1A62CB,0xFF09756F,0xFF9F5410,0xFFBB354A,0xFF036998,0xFF517323,0xFF7551A4,0xFF52617C).let { Color(it[n.mod(it.size)]) }

@Composable fun CalendarStrip(day:Long,month:Boolean,marker:(Long)->Boolean,select:(Long)->Unit) {
    val current=date(day)
    val first=if(month)monday(current.withDayOfMonth(1).toEpochDay())else monday(day)
    val last=if(month)monday(current.withDayOfMonth(current.lengthOfMonth()).toEpochDay())+6 else first+6
    val base=today()
    Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(3.dp)) {
        Row(Modifier.fillMaxWidth()) {
            weekdayNames.forEach { Text(it,Modifier.weight(1f),color=muted,fontSize=13.sp,textAlign=TextAlign.Center) }
        }
        for(week in first..last step 7) {
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                for(cell in week..week+6) {
                    val active=cell==day
                    val today=base==cell
                    val off=month&&date(cell).monthValue!=current.monthValue
                    val marked=marker(cell)
                    val shade=when { active -> colors.onPrimary; today -> colors.primary; off -> muted.copy(alpha=.72f); else -> colors.onSurface }
                    Column(Modifier.weight(1f).heightIn(min=49.dp).clip(RoundedCornerShape(14.dp))
                        .background(if(active)colors.primary else if(today)colors.primaryContainer else Color.Transparent)
                        .clickable(role=Role.Button){select(cell)}.clearAndSetSemantics {
                            contentDescription=shortDate(cell)+weekName(cell)+if(marked)"，有安排"else ""
                            selected=active; onClick {select(cell);true}
                        }.padding(vertical=6.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(4.dp,Alignment.CenterVertically)){
                        Text(date(cell).dayOfMonth.toString(),fontSize=if(largeText)13.sp else 16.sp,lineHeight=22.sp,fontWeight=if(today||active)FontWeight.Bold else FontWeight.Medium,color=shade)
                        Box(Modifier.size(5.dp).background(if(marked)if(active)shade else colors.primary else Color.Transparent,CircleShape))
                    }
                }
            }
        }
    }
}
@Composable fun DateBar(day:Long,step:Int,title:String,sub:String="",select:(Long)->Unit) {
    fun move(n:Int) = select(if(step==0)date(day).plusMonths(n.toLong()).toEpochDay() else day+step*n)
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
        IconTap(R.drawable.ic_chevron_left,"上一段日期"){move(-1)}
        Column(Modifier.weight(1f),horizontalAlignment=Alignment.CenterHorizontally) {
            Text(title,style=MaterialTheme.typography.titleSmall,color=colors.onSurface,textAlign=TextAlign.Center)
            if(sub.isNotBlank()) Text(sub,style=MaterialTheme.typography.bodySmall,color=muted,textAlign=TextAlign.Center)
        }
        IconTap(R.drawable.ic_chevron_right,"下一段日期"){move(1)}
    }
}
@Composable fun Schedule(u:Hub) {
    val d=u.d; val day=u.selectedDay; val mode=u.scheduleView
    val office by u.app.academic.state.collectAsState()
    val start=monday(day)
    var listView by rememberSaveable{mutableStateOf(false)}
    val grid=mode==0 && !listView
    val displayTerm=if(d.term.monday==0L && office.calendarMonday!=0L)d.term.copy(monday=office.calendarMonday) else d.term
    val days=when{
        mode!=0 -> listOf(day)
        start==monday(u.day) -> (u.day..start+6).toList()+(start until u.day).toList()
        else -> (start..start+6).toList()
    }
    val ym=YearMonth.from(date(day))
    val title=when(mode) {
        0->displayTerm.weekLabel(day)
        1->if(largeText)shortDate(day)else shortDate(day)+"  "+weekName(day)
        else -> "${ym.year}年${ym.monthValue}月"
    }
    val subtitle=when(mode){
        0->if(largeText)"${date(start).monthValue}.${date(start).dayOfMonth} — ${date(start+6).monthValue}.${date(start+6).dayOfMonth}"
            else "${shortDate(start)} — ${shortDate(start+6)}"
        1->if(largeText)weekName(day)+" · "+displayTerm.weekLabel(day)else displayTerm.weekLabel(day)
        else->displayTerm.weekLabel(day)
    }
    CalendarPage("课表",actions={
        if(u.day!=day) LinkButton("今天"){u.selectedDay=u.day}
        IconTap(R.drawable.ic_import,"导入课表"){u.open(Dest.IMPORT_COURSES)}
        IconTap(R.drawable.ic_settings_2,"课表设置"){u.open(Dest.TERM)}
        IconTap(R.drawable.ic_plus,"添加课程",colors.primary){u.open(Dest.COURSE,day=day)}
    },controls={
        item { Tabs(listOf("周视图","日视图","月视图","考试安排"),mode){
            if(it==3)u.open(Dest.ACADEMIC,id="exams") else u.scheduleView=it
        } }
        if(mode==0)item{
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                Box(Modifier.weight(1f)){
                    DateBar(day,7,if(displayTerm.monday==0L)"${date(start).year} 年" else title,subtitle){u.selectedDay=it}
                }
                LinkButton(if(grid)"列表" else "网格"){listView=!listView}
            }
            if(office.linked){
                val review=office.issue.isNotBlank() || office.reviewLocal.isNotEmpty() || office.skippedLessons.isNotEmpty()
                Row(Modifier.fillMaxWidth().clickable{u.open(Dest.ACADEMIC)}.heightIn(min=40.dp),
                    verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween){
                    Note("教务 ${office.lessons.size} 课次 · ${office.exams.size} 场考试",Modifier.weight(1f))
                    Note(when{
                        review->"待核对 ›"
                        office.auto->"自动同步 ›"
                        else->"同步已暂停 ›"
                    },color=if(review)colors.error else colors.primary)
                }
            }
        }
        if(mode!=0)item {
            Sheet(pad=11) {
                DateBar(day,when(mode){0->7;1->1;else->0},title,subtitle){u.selectedDay=it}
                if(mode==2) {
                    Spacer(Modifier.height(6.dp))
                    CalendarStrip(day,mode==2,{i->d.courses.any { it.meets(i,d.term) }}){
                        u.selectedDay=it
                    }
                }
            }
        }
    }) {
        val has=days.any { d.classes(it).isNotEmpty() || d.term.holidays.containsKey(it) }
        if(grid && has)item{WeekGrid(u,office,start)}
        item {
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.CenterVertically) {
                LinkButton(if(largeText)"空闲"else "空闲时段"){u.open(Dest.FREE,day=day)}
                LinkButton(if(largeText)"调休"else "调休安排"){u.open(Dest.HOLIDAY,day=day)}
                LinkButton(if(largeText)"记录"else "修改记录"){u.open(Dest.HISTORY)}
            }
        }
        if(office.linked && (!office.expired || office.canRecover()) && (mode!=0 || !office.auto))item {
            if(office.auto)LinkButton(if(office.issue.isNotBlank() || office.reviewLocal.isNotEmpty())"教务同步有待核对项" else "课表和考试已开启自动同步"){
                u.open(Dest.ACADEMIC)
            }else Action("一键导入课表和考试",R.drawable.ic_import,Modifier.fillMaxWidth(),secondary=true){
                u.work("正在查询课程和考试"){u.showOfficeImport()}
            }
        }
        if(d.iwut.fresh && d.iwut.entries.isNotEmpty() && d.iwutChanges().size>0)item {Sheet(pad=0){IwutMenu(u)}}
        if(displayTerm.monday==0L) item { Sheet(pad=0){MenuItem(R.drawable.ic_calendar_range,"设置学期首周","确认开学日期和上下课时间"){u.open(Dest.TERM)}} }
        if(!has) item {
            Sheet {
                Blank(R.drawable.ic_calendar_plus,if(mode==0)"这一周没有课程" else "${dayTitle(day)}没有课程",
                    if(d.courses.isEmpty())"可从课表截图、Excel 或 PDF 开始，也可以手动添加。" else "试试切换日期，或查询空闲时段。","添加课程"){u.open(Dest.COURSE,day=day)}
                Action("导入课表",R.drawable.ic_file_up,Modifier.fillMaxWidth()){u.open(Dest.IMPORT_COURSES)}
            }
        } else if(!grid)items(days,key={it}) { i->
            val rows=d.classes(i)
            val holiday=d.term.holidays[i]
            if(mode==0 && i==start && i<u.day && start==monday(u.day)) {
                Heading("本周早些时候")
            }
            Sheet(pad=14) {
                Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)){
                    Lead("${if(i==u.day && largeText)"今天" else weekName(i)}  ${shortDate(i)}",Modifier.weight(1f))
                    if(i==u.day && !largeText)Pill("今天")
                    IconTap(R.drawable.ic_plus,"${shortDate(i)}添加课程",colors.primary){u.open(Dest.COURSE,day=i)}
                }
                if(holiday!=null)Pill(if(holiday==0L)"放假"else "补 ${shortDate(holiday)} 的课",colors.tertiary)
                if(rows.isEmpty())Note("全天无课")
                rows.forEach { c->
                    val clash=rows.any { it.id!=c.id && it.start<c.end && it.end>c.start }
                    ClassRow(c,clash){u.open(Dest.COURSE_INFO,c.id,i)}
                }
            }
        }
        item { Action("添加考试",R.drawable.ic_graduation_cap,Modifier.fillMaxWidth(),secondary=true){u.push(Route(Dest.COURSE,day=day,course=Course(exam=true,onDay=day,color=2)))} }
    }
}
@Composable fun ClassRow(c:Course,clash:Boolean=false,click:()->Unit) {
    val ink=courseInk(c.color)
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick=click).padding(vertical=9.dp),horizontalArrangement=gap,verticalAlignment=Alignment.CenterVertically) {
        Column(Modifier.widthIn(min=53.dp),horizontalAlignment=Alignment.CenterHorizontally){
            Lead(clock(c.start));Note(clock(c.end))
        }
        Row(Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(ink.copy(alpha=.10f)).padding(13.dp),
            verticalAlignment=Alignment.CenterVertically,horizontalArrangement=gap) {
            Column(Modifier.weight(1f)) {
                Lead((if(c.exam)"考试 · " else "")+c.name,color=ink)
                val detail=listOf(c.place,c.teacher,c.campus).filter { it.isNotBlank() }.joinToString(" · ")
                if(detail.isNotEmpty())Note(detail)
                if(clash) Note("与其他安排冲突",color=colors.error)
            }
            Glyph(R.drawable.ic_chevron_right,16,ink)
        }
    }
}

@Composable fun TermSettings(u:Hub) {
    val d=u.d
    val baseline by saved(d.term)
    var t by saved(baseline)
    var weeks by rememberSaveable { mutableStateOf(t.weeks.toString()) }
    var error by rememberSaveable { mutableStateOf("") }
    Form("学期与作息",u::back) {
        FormBlock("教学周") {
            CalendarButton("第一周的任意一天",t.monday){t=t.copy(monday=monday(it))}
            Note(if(t.monday>0)"第一周从 ${date(t.monday)}（周一）开始。校内时间均为北京时间。" else "请选择学校校历中的第一周，系统按周一开始计算。")
            Field("教学周数",weeks,number=true,max=2){weeks=it}
        }
        FormBlock("上下课时间") {
            Note("下方是可编辑的节次模板，请按实际作息校准。以节次录入的课程将同步调整。")
            t.slots.forEachIndexed { i,s->
                Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(7.dp)) {
                    Note("${i+1}")
                    TimeButton("上课",s.start,Modifier.weight(1f)){m->t=t.copy(slots=t.slots.mapIndexed{j,p->if(j==i)p.copy(start=m)else p})}
                    TimeButton("下课",s.end,Modifier.weight(1f)){m->t=t.copy(slots=t.slots.mapIndexed{j,p->if(j==i)p.copy(end=m)else p})}
                }
            }
            Wrap {
                Action("增加节次",secondary=true,enabled=t.slots.size<24&&t.slots.last().end<=1384){
                    val prev=t.slots.last().end;t=t.copy(slots=t.slots+Period(prev+10,prev+55))
                }
                LinkButton("移除末节",colors.error){if(t.slots.size>1)t=t.copy(slots=t.slots.dropLast(1))}
            }
        }
        if(error.isNotBlank())Body(error,color=colors.error)
        Action("保存学期设置",R.drawable.ic_check,Modifier.fillMaxWidth()){
            val next=t.copy(weeks=weeks.toIntOrNull()?:0)
            error=when {
                next.monday==0L -> "请先选择学期第一周"
                !next.ok()-> "教学周数应为 1 至 52，各节时间必须顺序排列且不能重叠"
                d.courses.any { c-> c.weeks.any{it>next.weeks} || c.toSlot>next.slots.size } -> "已有课程超出新的周次或节次范围"
                else->""
            }
            if(error.isEmpty()) {
                val apply={u.save("学期与作息已更新"){
                    require(it.term==baseline){"学期设置已有变动，请重新打开"}
                    it.updateTerm(next)
                }}
                if(d.courses.any {it.onDay==0L || it.fromSlot>0})u.confirm("更新课程时间","按周次或节次安排的课程和提醒会一同调整，可在修改记录中撤销。","继续",apply)
                else apply()
            }
        }
    }
}
@Composable fun Holidays(u:Hub) {
    val d=u.d
    var at by rememberSaveable { mutableLongStateOf(u.page.day) }
    var to by rememberSaveable { mutableLongStateOf(0L) }
    var mode by rememberSaveable { mutableIntStateOf(0) }
    Form("放假与调休",u::back){
        FormBlock {
            CalendarButton("需要调整的日期",at){at=it}
            Tabs(listOf("放假停课","按其他日期上课"),mode){mode=it}
            if(mode==1)CalendarButton("采用哪天的正常课表",to){to=it}
            Note("只改变每周重复的课程，单独添加的考试和补课不受影响。")
            Action("确认调整",modifier=Modifier.fillMaxWidth(),enabled=mode==0||(to>0L&&to!=at)){
                val target=if(mode==1)to else 0L
                u.confirm("调整 ${shortDate(at)}","${if(target>0)"改按 ${date(target)} 的常规课表上课" else "取消当天的常规课程"}，同时更新相关提醒。"){
                    u.change("已更新调休"){s->s.revise("调整 ${date(at)}",emptyList(),emptyList(),newTerm=s.term.copy(holidays=s.term.holidays+(at to target)))}
                }
            }
        }
        if(d.term.holidays.isNotEmpty()) FormBlock("已设置") {
            d.term.holidays.toSortedMap().forEach { (day,target)->
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Body("${date(day)}  "+if(target==0L)"放假" else "按 ${date(target)} 上课",Modifier.weight(1f))
                    IconTap(R.drawable.ic_trash_2,"移除调休",colors.error){u.confirm("恢复当天课表","移除 ${date(day)} 的调休安排？","移除"){
                        u.change("已恢复"){s->s.revise("移除调休",emptyList(),emptyList(),newTerm=s.term.copy(holidays=s.term.holidays-day))}
                    }}
                }
            }
        }
    }
}
@Composable fun FreeTime(u:Hub,r:Route) {
    var day by rememberSaveable{mutableLongStateOf(r.day)}
    var length by rememberSaveable { mutableIntStateOf(1) }
    val n=listOf(15,30,60,90,120)[length]
    val ranges=u.d.free(day,if(day==u.day)maxOf(480,minute(u.tick))else 480,1320,n)
    Form("空闲时段",u::back) {
        FormBlock {
            CalendarButton("查询日期",day){day=it}
            Lead("至少需要多长时间")
            Choices(listOf("15 分钟","30 分钟","1 小时","1.5 小时","2 小时"),length){length=it}
            Note("按 08:00 至 22:00 已录入的课程和考试计算，今天仅展示当前时间之后的时段。")
        }
        Sheet(pad=0) {
            if(ranges.isEmpty())Blank(R.drawable.ic_calendar_search,"没有合适的空档","试试其他日期或缩短时长。")
            ranges.forEach { p-> MenuItem(R.drawable.ic_clock_3,p.span,"可用 ${durationLabel((p.end-p.start)*MINUTE)} · 添加待办",colors.secondary){
                u.newTodo(Todo(due=time(day,p.start+n),note="计划时段 ${date(day)} ${clock(p.start)}–${clock(p.start+n)}"))
            } }
        }
    }
}
