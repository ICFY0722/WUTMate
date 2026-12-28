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

import android.content.Intent
import androidx.core.net.toUri
import android.provider.OpenableColumns
import java.time.YearMonth

@Composable fun TodoRow(u:Hub,t:Todo) {
    val overdue=!t.done && t.due in 1 until u.tick
    val color=when { t.done->muted;overdue || t.priority==2->colors.error; t.priority==0->muted; else ->colors.primary }
    Row(Modifier.fillMaxWidth().clickable(role=Role.Button){u.viewTodo(t.id)}.padding(end=14.dp,top=7.dp,bottom=7.dp),
        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(4.dp)){
        IconTap(if(t.done)R.drawable.ic_circle_check else R.drawable.ic_circle,
            if(t.done)"撤销完成 ${t.title}" else "完成 ${t.title}",if(t.done)colors.secondary else color){u.toggle(t)}
        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)){
            Text(t.title,style=MaterialTheme.typography.titleSmall,color=if(t.done)muted else colors.onSurface,
                textDecoration=if(t.done)androidx.compose.ui.text.style.TextDecoration.LineThrough else null)
            val parts=buildList {
                if(t.done)add("完成于 "+whenText(t.finished))
                else if(t.due>0)add((if(overdue)"已逾期 · "else "")+whenText(t.due))
                else add("未设截止时间")
                if(t.steps.isNotEmpty())add("子任务 ${t.steps.count{it.done}}/${t.steps.size}")
                if(t.repeat!=Repeat.NONE)add(t.repeat.label)
                if(t.tags.isNotEmpty())add(t.tags.take(2).joinToString("、"))
            }
            Note(parts.joinToString(" · "),color=if(overdue)colors.error else muted)
        }
        if(t.priority==2 && !t.done)Glyph(R.drawable.ic_flag,17,colors.error,"高优先级")
        else Glyph(R.drawable.ic_chevron_right,16,muted)
    }
}
@Composable fun TodoList(u:Hub) {
    val d=u.d
    var query by rememberSaveable { mutableStateOf("") }
    var searching by rememberSaveable { mutableStateOf(false) }
    val filter=u.todoView
    val day=if(filter==4)u.todoDay else u.day
    val base=monday(day)
    val tasks=d.todos.filter { t->
        (query.isBlank()||listOf(t.title,t.note,t.tags.joinToString(),t.steps.joinToString{it.label}).any { it.contains(query.trim(),true) }) &&
        when(filter){
            0->!t.done && (t.due==0L||t.belongs(day))
            1->!t.done && t.due>0 && today(t.due) in base..base+6
            2->!t.done && t.due in 1 until u.tick
            3->!t.done
            4->t.belongs(day)
            else->t.done || t.completions.isNotEmpty()
        }
    }.ordered()
    val overdue=d.todos.count { !it.done && it.due in 1 until u.tick }
    fun add(){u.newTodo(if(filter==4)Todo(due=time(day,1080)) else Todo())}
    CalendarPage("待办",actions={
        IconTap(R.drawable.ic_search,"搜索待办"){searching=!searching;query=""}
        IconTap(R.drawable.ic_calendar_days,"待办日历"){u.todoView=4;u.todoDay=u.day}
        IconTap(R.drawable.ic_plus,"添加待办",colors.primary){add()}
    },controls={
        if(searching)item{Field("搜索标题、备注和标签",query){query=it}}
        item {
            FilterBar(listOf("今天","本周","逾期"+if(overdue>0)" $overdue"else "","全部","日历","完成记录"),filter){u.todoView=it}
        }
        if(filter==4) item {
            Sheet(pad=10) {
                val m=YearMonth.from(date(day))
                DateBar(day,0,"${m.year}年${m.monthValue}月",shortDate(day)+" "+weekName(day)){u.todoDay=it}
                CalendarStrip(day,true,{i->d.todos.any { it.belongs(i)&&!it.done }}){u.todoDay=it}
            }
        }
    }) {
        if(filter==0&&overdue>0)item { Sheet(pad=0){MenuItem(R.drawable.ic_circle_alert,"有 $overdue 项待办已逾期","查看并调整截止时间",colors.error){u.todoView=2}} }
        if(tasks.isEmpty()) item {
            Sheet {
                Blank(R.drawable.ic_list_checks,if(query.isNotBlank())"没有匹配结果" else listOf("今天的清单是空的","本周暂无到期待办","没有逾期任务","没有未完成的待办","这天没有安排","还没有完成记录")[filter],
                    if(filter==5)"勾选待办后，这里会保留完成时间。" else if(query.isNotBlank())"可换个关键词查找。"else "记一件要做的事，或从通知中提取任务。",
                    if(filter==5)"" else "添加待办",::add)
            }
        } else {
            item { Note("共 ${tasks.size} 项"+if(filter==0&&tasks.any{it.due==0L})"，含未设截止时间的待办" else "") }
            items(tasks,key={it.id}) { t ->
                Sheet(pad=0) {
                    TodoRow(u,t)
                    if(filter==5&&t.completions.isNotEmpty()) {
                        Div()
                        Note(t.completions.takeLast(3).reversed().joinToString("\n"){"完成于 ${timestamp(it)}"},Modifier.padding(15.dp))
                    }
                }
            }
        }
    }
}
@Composable fun TodoEditor(u:Hub,r:Route) {
    val initial by saved(u.d.todos.filter{it.id==r.id})
    val original=initial.singleOrNull()
    if(r.id.isNotBlank() && original==null){Gone(u,"未找到待办");return}
    var t by saved(original?:r.todo?:Todo())
    var tag by rememberSaveable { mutableStateOf(t.tags.joinToString("，")) }
    var step by rememberSaveable { mutableStateOf("") }
    var error by rememberSaveable { mutableStateOf("") }
    val context=LocalContext.current
    val pick=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->
        if(uri!=null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION)
                val title=context.contentResolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)?.use{if(it.moveToFirst())it.getString(0)else null}?:"附件"
                t=t.copy(files=(t.files+Attachment(uri.toString(),title)).distinctBy { it.uri })
            }.onFailure { u.toast("文件提供方未允许长期访问，请更换文件位置") }
        }
    }
    fun submit() {
        val txt=t.title.trim()
        error=when {
            txt.isBlank()->"请填写待办标题"
            t.repeat!=Repeat.NONE && t.due<=0 ->"重复待办需要截止时间"
            else->""
        }
        if(error.isNotBlank())return
        val value=t.copy(title=txt,tags=tag.words().take(20),steps=t.steps+listOfNotNull(step.trim().takeIf(String::isNotBlank)?.let{Step(it)}),
            updated=now(),history=if(original!=null&&original.due!=t.due) (t.history+"${timestamp(now())} 更新截止时间为 ${timestamp(t.due)}").takeLast(80)else t.history)
        val action={ u.save("待办已保存"){ s->
            require(s.todos.find { it.id==value.id }==original){"待办已有变动，请返回后重新打开"}
            s.todo(value)
        } }
        if(original!=null && original.due!=value.due) u.confirm("更新截止时间","后续提醒会按新时间重新安排。","保存",action)
        else action()
    }
    Form(if(original==null)"添加待办" else "编辑待办",u::back,{LinkButton("保存",onClick=::submit)}) {
        FormBlock {
            Field("要做什么",t.title,lines=2,max=200){t=t.copy(title=it)}
            if(error.isNotBlank())Body(error,color=colors.error)
            Toggle("设置截止时间",t.due>0,"不确定日期时可以暂时留空。"){
                t=t.copy(due=if(it)time(u.day+if(minute(now())>=1200)1 else 0,1200)else 0,repeat=if(it)t.repeat else Repeat.NONE)
            }
            if(t.due>0){
                CalendarButton("截止日期",today(t.due)){t=t.copy(due=time(it,minute(t.due)))}
                TimeButton("截止时刻",minute(t.due)){t=t.copy(due=time(today(t.due),it))}
                if(t.due<=u.tick)Note("已超过这项任务的截止时间。",color=colors.tertiary)
                Lead("重复")
                Choices(Repeat.entries.map{it.label},t.repeat.ordinal){t=t.copy(repeat=Repeat.entries[it])}
                if(t.repeat!=Repeat.NONE)Note("每次手动完成后会留下记录，并移到下一个周期。")
            }
            Lead("优先级")
            Choices(listOf("低","普通","高"),t.priority){t=t.copy(priority=it)}
            Field("标签",tag,hint="多个标签用逗号分隔"){tag=it}
        }
        FormBlock("子任务"){
            t.steps.forEachIndexed { i,s->
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Checkbox(s.done,{t=t.copy(steps=t.steps.mapIndexed{j,v->if(i==j)v.copy(done=!v.done)else v})})
                    Body(s.label,Modifier.weight(1f))
                    IconTap(R.drawable.ic_x,"移除子任务"){t=t.copy(steps=t.steps.filterIndexed{j,_->j!=i})}
                }
            }
            Row(verticalAlignment=Alignment.CenterVertically) {
                Field("新增一步",step,Modifier.weight(1f),max=200){step=it}
                IconTap(R.drawable.ic_plus,"加入子任务",colors.primary,step.isNotBlank()){t=t.copy(steps=t.steps+Step(step.trim()));step=""}
            }
            Field("备注",t.note,lines=3,max=4000){t=t.copy(note=it)}
            t.files.forEach { f->
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Body(f.title,Modifier.weight(1f))
                    IconTap(R.drawable.ic_x,"移除附件"){t=t.copy(files=t.files-f)}
                }
            }
            Action("关联附件",R.drawable.ic_paperclip,secondary=true){pick.openSystem(context,arrayOf("*/*"))}
            if(u.d.courses.isNotEmpty()){
                Lead("关联课程")
                Wrap {
                    Choice("无",t.courseId.isEmpty()){t=t.copy(courseId="")}
                    u.d.courses.forEach { c->Choice(c.name,t.courseId==c.id){t=t.copy(courseId=c.id)} }
                }
            }
        }
        FormBlock("提醒方式") {
            val rule=t.rule?:u.d.reminders.rule(Channel.TASK)
            Note(if(t.rule==null)"使用作业和待办的默认提醒。保存后可单独设置铃声和时间。" else "已自定义，保存后可在详情调整。")
            Wrap {
                Choice("跟随默认",t.rule==null){t=t.copy(rule=null)}
                Sound.entries.forEach { s->Choice(s.label,t.rule?.sound==s){t=t.copy(rule=rule.copy(sound=s))} }
            }
            if(t.due>0 && rule.sound!=Sound.OFF){
                Lead("提前提醒")
                Wrap {
                    listOf(0,10,30,60,120,180,1440,4320).forEach { n->
                        Choice(if(n==0)"到点" else durationLabel(n*MINUTE),n in rule.early){
                            t=t.copy(rule=rule.copy(early=if(n in rule.early)rule.early-n else (rule.early+n).sortedDescending()))
                        }
                    }
                }
                if(rule.early.none { t.due-it*MINUTE>u.tick } && rule.instants.isEmpty() && !rule.immediate)Note("当前没有未来的提醒，请选择更近的时间或到点提醒。",color=colors.tertiary)
            }
        }
        if(error.isNotBlank())Body(error,color=colors.error)
        Action("保存待办",R.drawable.ic_check,Modifier.fillMaxWidth(),click=::submit)
    }
}
@Composable fun TodoDetail(u:Hub,r:Route) {
    val t=u.d.todos.find { it.id==r.id }
    if(t==null){Gone(u,"未找到待办");return}
    val context=LocalContext.current
    Form("待办详情",u::back,{IconTap(R.drawable.ic_square_pen,"编辑待办"){u.open(Dest.EDIT_TODO,t.id)}}) {
        FormBlock {
            Wrap {
                Pill(if(t.done)"已完成"else listOf("低优先级","普通","高优先级")[t.priority],if(t.done)colors.secondary else if(t.priority==2)colors.error else colors.primary)
                if(t.repeat!=Repeat.NONE)Pill(t.repeat.label)
                t.tags.forEach { Pill(it,colors.secondary) }
            }
            Title(t.title)
            Body(if(t.due==0L)"没有截止时间" else "截止  ${timestamp(t.due)}",color=if(t.due in 1 until u.tick&&!t.done)colors.error else muted)
            if(t.note.isNotBlank())Body(t.note)
            t.steps.forEachIndexed{ i,s->
                Row(Modifier.fillMaxWidth().clickable { u.change { d->
                    val actual=d.todos.find{it.id==t.id}?:return@change d
                    d.todo(actual.copy(steps=actual.steps.mapIndexed{j,v->if(j==i)v.copy(done=!v.done)else v}))
                } },verticalAlignment=Alignment.CenterVertically) {
                    Box(Modifier.size(48.dp),contentAlignment=Alignment.Center){Checkbox(s.done,null)}
                    Body(s.label)
                }
            }
            Action(if(t.done)"撤销完成" else "完成待办",if(t.done)R.drawable.ic_undo_2 else R.drawable.ic_check,Modifier.fillMaxWidth()){u.toggle(t)}
            if(!t.done)Wrap {
                LinkButton("延期一天"){
                    val next=t.postpone(1)
                    u.confirm("延期一天","新截止时间为 ${timestamp(next.due)}，提醒将重新安排。","延期"){
                        u.change("已延期"){s->
                            require(t in s.todos){"待办已有变动，请重新核对"}
                            s.todo(next)
                        }
                    }
                }
                if(t.previousDue.isNotEmpty())LinkButton("撤销上次完成"){
                    val next=t.undoDone()
                    val stepNote=if(next.steps!=t.steps)"，同时恢复上次的子任务勾选"else ""
                    u.confirm("撤销上次完成","截止时间将恢复到 ${timestamp(next.due)}${stepNote}。提醒会重新安排。","撤销完成"){
                        u.change("已撤销"){s->
                            require(t in s.todos){"待办已有变动，请重新核对"}
                            s.todo(next)
                        }
                    }
                }
            }
        }
        Sheet(pad=0){
            MenuItem(R.drawable.ic_bell,"单独设置提醒",t.rule?.sound?.label?:"跟随默认设置"){u.open(Dest.ALERT,"t:"+t.id)}
            if(t.courseId.isNotEmpty())u.d.courses.find { it.id==t.courseId }?.let { c->
                MenuItem(R.drawable.ic_book_open,c.name,"关联课程"){u.open(Dest.COURSE_INFO,c.id)}
            }
            t.sources.forEach { id->MenuItem(R.drawable.ic_message_square_text,"查看原始消息",u.d.messages.find{it.id==id}?.info?.headline.orEmpty()){u.message(id)} }
            t.files.forEach { f->
                MenuItem(R.drawable.ic_paperclip,f.title){
                    runCatching {
                        val uri=f.uri.toUri()
                        require(uri.scheme=="content")
                        context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri,context.contentResolver.getType(uri)?:"*/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                    }.onFailure { u.toast("文件不可用，请重新关联附件") }
                }
            }
        }
        if(!t.done)u.d.suggest(t,u.tick)?.let { (day,slot)->
            Sheet(onTap={u.open(Dest.FREE,day=day)}) {
                Lead("可以安排在 ${dayTitle(day)} ${slot.span}",color=colors.primary)
                Note("依据已录入的课程与考试，预留一段学习时间。")
            }
        }
        if(t.completions.isNotEmpty()||t.history.isNotEmpty())FormBlock("变更与完成记录"){
            t.completions.reversed().take(50).forEach { Note("${timestamp(it)}  完成") }
            t.history.reversed().forEach{Note(it)}
        }
        Action("删除待办",R.drawable.ic_trash_2,Modifier.fillMaxWidth(),danger=true){
            u.confirm("删除待办","此操作也会移除完成记录和后续提醒。不会删除原始文件或通知。","删除"){
                u.save("待办已删除"){it.copy(todos=it.todos.filterNot {v->v.id==t.id})}
            }
        }
    }
}
