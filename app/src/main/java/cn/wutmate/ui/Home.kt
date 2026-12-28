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

private fun greeting(min:Int)=when(min) {
    in 300..659 -> "早上好"
    in 660..809 -> "中午好"
    in 810..1079 -> "下午好"
    in 1080..1439 -> "晚上好"
    else -> "夜深了"
}
@Composable fun Home(u:Hub) {
    val d=u.d
    val next=remember(d.courses,d.term,u.tick){d.upcoming(u.tick,false,1).firstOrNull()}
    val exams=remember(d.courses,d.term,u.tick){d.upcoming(u.tick,true)}
    val tasks=remember(d.todos,u.day) { d.pending().filter { it.due<=0 || today(it.due)<=u.day } }
    val soon=remember(d.todos,u.day) { d.pending().filter { it.due>0 && today(it.due) in u.day+1..u.day+7 } }
    val messages=remember(d.messages,u.day) { d.messages.filter { !it.archived && (it.info.important || it.pinned) && (today(it.received)==u.day || it.pinned || !it.read) } }
    val today=u.day
    LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(bottom=28.dp)) {
        item {
            Box(Modifier.fillMaxWidth()) {
                val wide=largeText||d.profile.nickname.length>9
                Image(painterResource(if(dark)R.drawable.campus_night else R.drawable.campus),contentDescription=null,
                    modifier=Modifier.matchParentSize(),contentScale=ContentScale.Crop,alignment=BiasAlignment(.28f,0f))
                val wash=if(dark)Color(0xFF071B35)else Color(0xFFE4F4FF)
                Box(Modifier.matchParentSize().background(Brush.horizontalGradient(
                    0f to wash.copy(alpha=if(wide).95f else .72f),
                    (if(wide).55f else .35f) to wash.copy(alpha=if(wide).78f else .46f),
                    .84f to Color.Transparent)))
                Column(Modifier.statusBarsPadding().padding(start=20.dp,end=14.dp,top=14.dp,bottom=35.dp).heightIn(min=121.dp)) {
                    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                        Text("${greeting(minute(u.tick))}，${d.profile.nickname}",Modifier.weight(1f),fontWeight=FontWeight.Bold,
                            fontSize=if(wide)22.sp else 25.sp,lineHeight=34.sp,color=if(dark)Color.White else Color(0xFF102F54))
                        Box(Modifier.clip(CircleShape).background(colors.surface.copy(alpha=.90f))) {
                            IconTap(R.drawable.ic_bell,"提醒设置") {u.open(Dest.REMINDERS)}
                        }
                    }
                    Column(Modifier.fillMaxWidth(if(wide).74f else .62f),verticalArrangement=Arrangement.spacedBy(7.dp)) {
                        Body("${shortDate(today)}  星期${weekdayNames[weekday(today)-1]}",color=if(dark)Color(0xFFCDE3FF) else Color(0xFF2D5279))
                        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(4.dp)) {
                            Glyph(R.drawable.ic_map_pin,15,colors.onPrimaryContainer);Note(d.profile.campus,color=colors.onPrimaryContainer)
                        }
                    }
                }
            }
        }
        item {
            Column(Modifier.padding(horizontal=16.dp).offset(y=(-14).dp),verticalArrangement=Arrangement.spacedBy(13.dp)) {
                Sheet(onTap={ if(next==null)u.go(1) else u.open(Dest.COURSE_INFO,next.course.id,next.day) }) {
                    val waiting=next!=null && next.start>u.tick
                    val count=when {
                        waiting->"还有 ${durationLabel(next!!.start-u.tick)}"
                        d.term.monday!=0L->d.term.weekLabel(today)
                        else->""
                    }
                    BoxWithConstraints(Modifier.fillMaxWidth()) {
                        val stack=largeText || maxWidth<270.dp
                        Column(verticalArrangement=Arrangement.spacedBy(7.dp)) {
                            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                                Glyph(R.drawable.ic_book_open,20,colors.primary)
                                Lead(if(next!=null&&!waiting)"正在上课" else "下一节课",Modifier.weight(1f))
                                if(!stack && count.isNotEmpty()) {
                                    if(waiting) Pill(count) else Note(count)
                                }
                                Glyph(R.drawable.ic_chevron_right,16,muted)
                            }
                            if(stack && count.isNotEmpty()){
                                if(waiting) Pill(count) else Note(count)
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    if(next==null) {
                        val empty=d.courses.none{!it.exam}
                        val headline=if(empty)"还没有课程" else if(d.classes(today).none{!it.exam})"今天没有课" else "今天的课已结束"
                        val hint=if(empty)"导入课表或手动添加课程" else "暂时没有后续课程安排"
                        if(largeText) {
                            Title(headline)
                            Note(hint)
                            if(empty)Action("添加",R.drawable.ic_plus,secondary=true){u.open(Dest.COURSE)}
                        } else Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=gap) {
                            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(5.dp)){
                                Title(headline)
                                Note(hint)
                            }
                            if(empty)Action("添加",R.drawable.ic_plus,secondary=true){u.open(Dest.COURSE)}
                        }
                    } else {
                        Title(next.course.name)
                        Spacer(Modifier.height(5.dp))
                        Body("${dayTitle(next.day,today)}  ${next.course.span}",color=colors.primary)
                        val line=listOf(next.course.teacher,next.course.where).filter(String::isNotBlank).joinToString("  ·  ")
                        if(line.isNotEmpty())Note(line)
                        if(next.day>today && d.classes(today).isEmpty())Note("今天没有课")
                    }
                }
                Sheet(pad=15,bg=colors.primaryContainer,onTap={u.open(Dest.BRIEF)}) {
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(12.dp),verticalAlignment=Alignment.CenterVertically) {
                        Fish(if(largeText)43 else 61)
                        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)){
                            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(5.dp)){
                                Lead("每日简报",color=colors.onPrimaryContainer);if(!largeText)Glyph(R.drawable.ic_sparkles,16,colors.primary)
                            }
                            Body(d.brief(today,u.tick),color=colors.onPrimaryContainer)
                        }
                        Glyph(R.drawable.ic_chevron_right,18,colors.primary)
                    }
                }
                Sheet(pad=7) {
                    val actions=listOf(Triple(R.drawable.ic_circle_plus,"添待办",colors.primary),Triple(R.drawable.ic_scan_text,"导消息",colors.secondary),
                        Triple(R.drawable.ic_calendar_search,"查空闲",colors.tertiary),Triple(R.drawable.ic_sparkles,"问小伴",colors.primary))
                    BoxWithConstraints(Modifier.fillMaxWidth()){
                        val columns=if(maxWidth<with(LocalDensity.current){13.sp.toDp()*12+48.dp})2 else 4
                        Column {
                            actions.indices.chunked(columns).forEach { row->
                                Row(Modifier.fillMaxWidth()) {
                                    row.forEach { i->
                                        val (ic,label,c)=actions[i]
                                        Column(Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).clickable(role=Role.Button){
                                            when(i){0->u.newTodo();1->u.open(Dest.ADD_NOTICE);2->u.open(Dest.FREE);else->u.open(Dest.CHAT)}
                                        }.padding(vertical=8.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(6.dp)) {
                                            Glyph(ic,24,c)
                                            Text(label,fontSize=13.sp,lineHeight=19.sp,color=colors.onSurface,textAlign=TextAlign.Center)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        item {
            Column(Modifier.padding(horizontal=17.dp)) {
                Heading("今日待办"+if(tasks.isEmpty())"" else "  ${tasks.size}","全部待办"){u.todoView=3;u.go(3)}
                Sheet(pad=0) {
                    if(tasks.isEmpty()) MenuItem(R.drawable.ic_circle_check,"今天还没有待办","记下作业、复习或生活安排",colors.secondary){u.newTodo()}
                    else tasks.take(4).forEachIndexed { i,t->if(i>0)Div();TodoRow(u,t) }
                }
                Spacer(Modifier.height(8.dp))
                Heading("重要消息","查看消息"){u.go(2)}
                Sheet(pad=0) {
                    if(messages.isEmpty()) MenuItem(R.drawable.ic_inbox,"暂无重要消息",if(d.capture.listener)"也可以主动分享消息到理小伴" else "管理来源或手动导入通知"){u.open(Dest.SOURCES)}
                    else messages.take(3).forEachIndexed { i,n -> if(i>0)Div();NoticeRow(u,n) }
                }
                if(exams.isNotEmpty()) {
                    Heading("近期考试","查看课表"){u.go(1)}
                    Sheet(pad=0){ exams.forEach { e->MenuItem(R.drawable.ic_graduation_cap,e.course.name,whenText(e.start)+"  "+e.course.where,colors.tertiary,
                        if(e.day==today)"今天" else "${e.day-today} 天后"){u.open(Dest.COURSE_INFO,e.course.id,e.day)} } }
                }
                if(soon.isNotEmpty()) {
                    Heading("即将到期","本周待办"){u.todoView=1;u.go(3)}
                    Sheet(pad=0){ soon.take(3).forEach { t->TodoRow(u,t) } }
                }
            }
        }
    }
}
