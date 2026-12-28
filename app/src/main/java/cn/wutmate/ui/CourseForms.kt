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

@Composable fun CourseEditor(u:Hub,r:Route) {
    val d=u.d
    val baseline by saved(d.courses.filter { it.id==r.id })
    val original=baseline.singleOrNull()
    if(r.id.isNotBlank() && original==null){Gone(u,"未找到课程");return}
    var c by saved(original?:r.course?:Course(onDay=if(d.term.monday==0L)r.day else 0,weekday=weekday(r.day),
        campus=d.profile.campus,weeks=(1..d.term.weeks).toList(),color=d.courses.size%8))
    var each by rememberSaveable { mutableStateOf(c.onDay==0L) }
    var single by rememberSaveable { mutableLongStateOf(if(c.onDay!=0L)c.onDay else r.day) }
    var range by rememberSaveable { mutableStateOf(c.weeks.ranges().ifBlank{"1-${d.term.weeks}"}) }
    var parity by rememberSaveable { mutableIntStateOf(0) }
    var error by rememberSaveable { mutableStateOf("") }
    val title=if(original!=null)"编辑日程" else if(c.exam)"添加考试" else "添加课程"
    Form(title,u::back){
        if(original==null && c.sourceId.isNotEmpty())d.messages.find{it.id==c.sourceId}?.let { n->
            FormBlock("按原文核对") {
                Body(n.text)
                Note(n.proposal().description("考试"),color=colors.tertiary)
                Note("原文缺少的字段使用可编辑的表单初值。请核实日期、考场和起止时间，再保存日程。")
            }
        }
        FormBlock {
            Tabs(listOf("课程","考试"),if(c.exam)1 else 0){c=c.copy(exam=it==1);if(c.exam)each=false}
            Field(if(c.exam)"考试科目" else "课程名称",c.name,max=200){c=c.copy(name=it)}
            Field("授课教师",c.teacher){c=c.copy(teacher=it)}
            Field(if(c.exam)"考场" else "教室",c.place){c=c.copy(place=it)}
            Field("校区",c.campus){c=c.copy(campus=it)}
            Wrap {
                repeat(8) { i->
                    Box(Modifier.size(48.dp).clip(CircleShape).clickable(role=Role.RadioButton){c=c.copy(color=i)}
                        .semantics { contentDescription="颜色 ${i+1}";selected=c.color==i },contentAlignment=Alignment.Center) {
                        Box(Modifier.size(32.dp).background(courseInk(i),CircleShape),contentAlignment=Alignment.Center) {
                            if(c.color==i) Glyph(R.drawable.ic_check,18,if(dark)Color.Black else Color.White)
                        }
                    }
                }
            }
        }
        FormBlock("日期与时间"){
            if(!c.exam) Tabs(listOf("每周安排","指定一天"),if(each)0 else 1){each=it==0}
            if(each) {
                if(d.term.monday==0L)Action("先设置学期",R.drawable.ic_settings_2,secondary=true){u.open(Dest.TERM)}
                Choices(weekdayNames.map{"周$it"},c.weekday-1){c=c.copy(weekday=it+1)}
                Field("教学周",range,hint="例如 1-8,10-16，也可单独填写周数"){range=it}
                Choices(listOf("全部","单周","双周"),parity){parity=it}
            } else CalendarButton("日期",single){single=it}
            TimeRange(c,d.term){c=it}
            Field("备注",c.memo,lines=2,max=1000){c=c.copy(memo=it)}
        }
        if(error.isNotBlank())Body(error,color=colors.error)
        Action("保存日程",R.drawable.ic_check,Modifier.fillMaxWidth()){
            val next=c.copy(name=c.name.trim(),onDay=if(each)0L else single,
                weeks=if(each)parseWeeks(range,d.term.weeks,parity).orEmpty()else emptyList())
            error=when {
                next.name.isBlank()->"请填写名称"
                each && d.term.monday==0L ->"请设置第一教学周"
                each && next.weeks.isEmpty()->"请检查周数和单双周，当前学期共 ${d.term.weeks} 周"
                !next.valid(d.term) ->"请检查起止时间和节次"
                else->""
            }
            if(error.isBlank()){
                val conflicts=d.conflicts(next)
                val apply={ u.save("日程已保存"){it.revise("$title · ${next.name}",listOfNotNull(original),listOf(next),next.sourceId)} }
                if(conflicts.isNotEmpty() || original!=null || next.sourceId.isNotBlank()) {
                    val detail=buildList{
                        add(next.name+"  "+(if(each)"每周${weekdayNames[next.weekday-1]}" else date(single).toString())+"  "+next.span)
                        if(next.where.isNotBlank())add(next.where)
                        if(conflicts.isNotEmpty())add(conflictText(conflicts))
                        add("将更新日程和后续提醒，可在修改记录中撤销。")
                    }.joinToString("\n")
                    u.confirm("确认保存",detail,if(conflicts.isEmpty())"确认保存" else "仍然保存",apply)
                }
                else apply()
            }
        }
    }
}
fun conflictText(rows:List<Event>)="与以下安排冲突，请核对后决定是否保留。\n"+rows.take(6).joinToString("\n"){ "${shortDate(it.day)} ${it.course.span} ${it.course.name}" }+
    if(rows.size>6) "\n共 ${rows.size} 处冲突" else ""
@Composable fun TimeRange(c:Course,t:Term,change:(Course)->Unit) {
    val bySlot=c.fromSlot>0
    Toggle("按节次设置",bySlot,"作息变化时自动更新时间"){
        change(if(it)c.copy(fromSlot=1,toSlot=1,start=t.slots.first().start,end=t.slots.first().end) else c.copy(fromSlot=0,toSlot=0))
    }
    if(bySlot){
        val choices=t.slots.indices.map {"${it+1}"}
        Note("从第 ${c.fromSlot} 节开始")
        Choices(choices,c.fromSlot-1){i->
            val end=maxOf(i,c.toSlot-1).coerceAtMost(t.slots.lastIndex)
            change(c.copy(fromSlot=i+1,toSlot=end+1,start=t.slots[i].start,end=t.slots[end].end))
        }
        Note("到第 ${c.toSlot} 节结束")
        Choices(choices,c.toSlot-1){i->
            val start=minOf(i,c.fromSlot-1)
            change(c.copy(fromSlot=start+1,toSlot=i+1,start=t.slots[start].start,end=t.slots[i].end))
        }
        Lead(c.span,color=colors.primary)
    } else Row(horizontalArrangement=gap) {
        TimeButton("开始",c.start,Modifier.weight(1f)){change(c.copy(start=it))}
        TimeButton("结束",c.end,Modifier.weight(1f)){change(c.copy(end=it))}
    }
}
@Composable fun CourseInfo(u:Hub,r:Route) {
    val d=u.d
    val c=d.courses.firstOrNull { it.id==r.id }
    if(c==null) { Gone(u,"这项日程已移除");return }
    val dates=c.days(d.term)
    val occurrence=if(r.day in dates)r.day else dates.firstOrNull{it>=u.day}?:dates.lastOrNull()
    Form(if(c.exam)"考试详情" else "课程详情",u::back,{IconTap(R.drawable.ic_square_pen,"编辑日程"){u.open(Dest.COURSE,c.id,r.day)}}){
        FormBlock {
            Pill(if(c.exam)"考试" else "课程",courseInk(c.color))
            Title(c.name)
            Lead(c.span,color=courseInk(c.color))
            if(c.onDay>0) Body("${date(c.onDay)}  ${weekName(c.onDay)}")
            else Body("每周${weekdayNames[c.weekday-1]} · 第 ${c.weeks.ranges()} 周")
            if(c.fromSlot>0) Note("第 ${c.fromSlot} 至 ${c.toSlot} 节")
            if(c.where.isNotBlank())Body("地点  ${c.where}")
            if(c.teacher.isNotBlank())Body("教师  ${c.teacher}")
            if(c.memo.isNotEmpty())Body(c.memo)
            if(c.cancelled.isNotEmpty()) Note("停课日期  "+c.cancelled.sorted().joinToString("、"){shortDate(it)})
            if(occurrence!=null && c.onDay==0L) Note("选中 ${date(occurrence)}")
            val clashes=d.conflicts(c)
            if(clashes.isNotEmpty())Body(conflictText(clashes),color=colors.error)
        }
        Sheet(pad=0) {
            MenuItem(R.drawable.ic_bell,"此日程提醒",c.rule?.sound?.label?:"跟随分类设置"){u.open(Dest.ALERT,"c:"+c.id)}
            MenuItem(R.drawable.ic_calendar_clock,if(c.exam)"变更考试安排" else "调课、停课或补课"){u.open(Dest.ADJUST,c.id,occurrence?:u.day)}
            MenuItem(R.drawable.ic_notebook_pen,"为此课程添加待办"){u.newTodo(Todo(courseId=c.id,tags=listOf(c.name)))}
            if(c.sourceId.isNotBlank())MenuItem(R.drawable.ic_message_square_text,"相关原文"){u.message(c.sourceId)}
        }
        Action("删除日程",R.drawable.ic_trash_2,Modifier.fillMaxWidth(),danger=true){
            u.confirm("删除${c.name}","将移除这项日程的全部安排和后续提醒。只想取消一次时，请使用停课。","删除"){
                u.save("已移除，可在修改记录撤销"){it.revise("删除 ${c.name}",listOf(c),emptyList())}
            }
        }
    }
}
@Composable fun Gone(u:Hub,message:String) {
    Form("详情",u::back){Blank(R.drawable.ic_info,message,"请返回列表查看最新内容。","返回",u::back)}
}
@Composable fun Adjust(u:Hub,r:Route) {
    val d=u.d
    val source=d.messages.firstOrNull { it.id==r.text }
    if(r.text.isNotBlank() && source==null){Gone(u,"来源消息已清理");return}
    val proposal=remember(source){source?.proposal()?:CourseProposal()}
    val original=d.courses.firstOrNull { it.id==r.id }
    var selected by rememberSaveable { mutableStateOf(original?.id.orEmpty()) }
    val c=d.courses.firstOrNull{it.id==selected}
    var type by rememberSaveable { mutableIntStateOf(when(source?.info?.change) { "停课"->1;"补课"->2;else->0 }) }
    val dates=c?.days(d.term).orEmpty()
    var oldDay by rememberSaveable(selected){mutableLongStateOf(proposal.oldDay.takeIf{it>0}?:r.day.takeIf{it in dates}?:dates.firstOrNull{it>=u.day}?:dates.lastOrNull()?:r.day)}
    var target by rememberSaveable(selected) { mutableLongStateOf(proposal.newDay.takeIf{it>0}?:oldDay) }
    var next by saved(c?.let{proposal.draft(it)}?:Course())
    var error by rememberSaveable {mutableStateOf("")}
    Form("调整日程",u::back) {
        if(source!=null) FormBlock("通知原文") {
            Body(source.text)
            Note(proposal.description(source.info.change),color=colors.tertiary)
            Note(if(type==1)"请核对要取消的那一次课。确认前不会更改课表。" else
                "未明确的字段沿用原课程或选中日期。只给出开课时间时暂按原时长填写，请核准结束时间。")
        }
        if(original==null)FormBlock("选择要调整的课程"){
            if(d.courses.isEmpty()) Action("添加课程",R.drawable.ic_plus){u.open(Dest.COURSE)}
            d.courses.forEach { item->
                Choice("${item.name} · ${if(item.onDay!=0L) shortDate(item.onDay) else "周${weekdayNames[item.weekday-1]}"} ${item.span}",item.id==selected){
                    selected=item.id;next=proposal.draft(item)
                }
            }
        }
        if(c!=null){
            FormBlock(c.name) {
                Tabs(listOf("调课","停课","补课"),type){type=it}
                if(type!=2) {
                    CalendarButton("原上课日期",oldDay){oldDay=it}
                    Note(if(oldDay in dates)"${c.span}  ${c.where}" else "所选日期没有这节课，请重新选择。")
                }
                if(type!=1) {
                    CalendarButton("新的日期",target){target=it}
                    TimeRange(next,d.term){next=it}
                    Field("新教室",next.place){next=next.copy(place=it)}
                    Field("校区",next.campus){next=next.copy(campus=it)}
                }
            }
            if(error.isNotEmpty()) Body(error,color=colors.error)
            Action("核对修改",modifier=Modifier.fillMaxWidth()){
                val replacement=next.copy(onDay=target,sourceId=source?.id?:c.sourceId)
                val name=listOf("调课","停课","补课")[type]
                error=when {
                    type!=2 && oldDay !in dates ->"原上课日期无效"
                    type!=1 && !replacement.valid(d.term)->"请检查新时间"
                    type==0 && target==oldDay && next.start==c.start && next.end==c.end && next.where==c.where->"时间和地点均未变化"
                    else -> ""
                }
                if(error.isBlank()) {
                    val before=if(type==2) emptyList() else listOf(c)
                    val after=buildList {
                        if(type!=2 && c.onDay==0L)add(c.copy(cancelled=c.cancelled+oldDay))
                        if(type!=1)add(replacement)
                    }
                    val collisions=if(type==1)emptyList()else d.copy(courses=d.courses-before+after).conflicts(replacement)
                    val summary=buildList {
                        if(type!=2)add("取消 ${date(oldDay)} ${c.span}")
                        if(type!=1)add("新增 ${date(target)} ${next.span} ${next.where}")
                        if(collisions.isNotEmpty())add(conflictText(collisions))
                    }.joinToString("\n")
                    u.confirm("$name · ${c.name}",summary,"确认修改"){
                        u.save("课表已更新，可撤销"){s->
                            require(c in s.courses && s.term==d.term){"课程或学期已有变化，请重新核对"}
                            if(source!=null)require(s.messages.any{it.id==source.id&&!it.scheduleHandled}){"来源已被处理或清理"}
                            s.revise("$name · ${c.name}",before,after,source?.id.orEmpty())
                        }
                    }
                }
            }
        }
    }
}
@Composable fun Revisions(u:Hub) {
    PageList("修改记录",u::back){
        if(u.d.revisions.isEmpty())item{Blank(R.drawable.ic_history,"没有修改记录","调整课程或学期后可在这里撤销。")}
        items(u.d.revisions,key={it.id}) { r->
            Sheet {
                Lead(r.label)
                Note(timestamp(r.at))
                if(r.before.isNotEmpty())Note("原来  "+r.before.take(4).joinToString { it.name+" "+it.span })
                if(r.after.isNotEmpty())Note("更新  "+r.after.take(4).joinToString { it.name+" "+it.span })
                Wrap {
                    if(r.sourceId.isNotBlank())LinkButton("查看原文"){u.message(r.sourceId)}
                    if(!r.undone)LinkButton("撤销修改"){u.confirm("撤销此修改","恢复修改前的安排并重排提醒。","撤销"){u.change("已撤销"){it.undo(r)}}} else Note("已撤销")
                }
            }
        }
    }
}
