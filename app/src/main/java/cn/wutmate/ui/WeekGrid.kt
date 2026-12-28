package cn.wutmate.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import cn.wutmate.R
import cn.wutmate.domain.*
import kotlin.math.abs

// An exact school range spans its section rows. Off-hours get their own rows.
// Group collisions in the same cells so no course is hidden behind a later one.
internal data class WeekBlock(val top:Int,val bottom:Int,val courses:List<Course>)
internal fun weekBlocks(rows:List<Course>,slots:List<Period>):List<WeekBlock>{
    val result=mutableListOf<WeekBlock>()
    for(c in rows.sortedBy{it.start}){
        val top=slots.indexOfFirst{it.end>c.start}.let{if(it<0)slots.lastIndex else it}
        val bottom=maxOf(top,slots.indexOfLast{it.start<c.end})
        val last=result.lastOrNull()
        if(last!=null && last.bottom>=top)
            result[result.lastIndex]=WeekBlock(last.top,maxOf(bottom,last.bottom),last.courses+c)
        else result+=WeekBlock(top,bottom,listOf(c))
    }
    return result
}

@Composable internal fun WeekGrid(u:Hub,office:AcademicSnapshot,start:Long){
    val d=u.d
    val days=(start..start+6).toList()
    val rows=remember(start,d.term,d.courses){days.map{d.classes(it)}}
    val slots=remember(rows,d.term.slots,office.lessonTime){
        val meetings=rows.flatten()
        val useOffice=office.lessonTime!=0L || meetings.any{it.memo.startsWith("本科教务 · ")}
        val base=if(useOffice)officePeriods(d.term.slots) else d.term.slots
        buildList{
            if(meetings.any{it.start<base.first().start})add(Period(0,base.first().start))
            addAll(base)
            if(meetings.any{it.end>base.last().end})add(Period(base.last().end,1440))
        }
    }
    val offset=if(slots.first().start==0 && d.term.slots.first().start!=0)1 else 0
    val scale=LocalDensity.current.fontScale.coerceAtLeast(1f)
    val height=52.dp*scale
    val scroll=rememberScrollState()
    BoxWithConstraints(Modifier.fillMaxWidth()){
        val rail=37.dp*scale
        val width=maxOf(maxWidth,rail+7*39.dp*scale)
        val swipe=if(width>maxWidth)Modifier.horizontalScroll(scroll) else Modifier.pointerInput(start){
            var distance=0f
            detectHorizontalDragGestures(onDragStart={distance=0f},onDragEnd={
                if(abs(distance)>55.dp.toPx())u.selectedDay+=if(distance<0)7L else -7L
            }){_,delta->distance+=delta}
        }
        Column(swipe.width(width)){
            Row(verticalAlignment=Alignment.CenterVertically){
                Text("节次",Modifier.width(rail),color=muted,fontSize=11.sp,textAlign=TextAlign.Center)
                for(day in days){
                    val today=day==u.day
                    val ink=if(today)colors.onPrimary else colors.onSurface
                    Column(Modifier.weight(1f).padding(horizontal=1.dp).clip(RoundedCornerShape(12.dp))
                        .background(if(today)colors.primary else Color.Transparent)
                        .clickable{u.atDate(day)}.semantics{contentDescription=shortDate(day)+weekName(day)+"，查看当天"}
                        .heightIn(min=50.dp).padding(vertical=3.dp),horizontalAlignment=Alignment.CenterHorizontally){
                        Text(weekdayNames[weekday(day)-1],color=if(today)ink else muted,fontSize=12.sp,lineHeight=17.sp)
                        Text(date(day).dayOfMonth.toString(),color=ink,fontSize=16.sp,lineHeight=21.sp,fontWeight=FontWeight.Bold)
                        d.term.holidays[day]?.let{Text(if(it==0L)"休" else "补",color=ink,fontSize=10.sp)}
                    }
                }
            }
            Row(Modifier.fillMaxWidth().height(height*slots.size)){
                Column(Modifier.width(rail)){
                    slots.forEachIndexed{i,p->
                        val label=when{
                            i<offset->"早"
                            p.end==1440->"晚"
                            else->(i+1-offset).toString()
                        }
                        Column(Modifier.height(height).fillMaxWidth(),horizontalAlignment=Alignment.CenterHorizontally,
                            verticalArrangement=Arrangement.Center){
                            Text(label,color=colors.onSurface,fontWeight=FontWeight.Bold,fontSize=14.sp,lineHeight=17.sp)
                            if(i>=offset && p.end!=1440){
                                Text(clock(p.start),color=muted,fontSize=10.sp,lineHeight=13.sp)
                                Text(clock(p.end),color=muted,fontSize=10.sp,lineHeight=13.sp)
                            }
                        }
                    }
                }
                days.forEachIndexed{i,day->
                    Box(Modifier.weight(1f).fillMaxHeight().background(if(day==u.day)colors.primary.copy(alpha=.055f) else colors.surface)){
                        Column{
                            slots.forEach{ _ ->
                                Box(Modifier.height(height).fillMaxWidth().border(.5.dp,colors.outline.copy(alpha=.11f)))
                            }
                        }
                        val blocks=remember(rows[i],slots){weekBlocks(rows[i],slots)}
                        for(block in blocks){
                            val items=block.courses
                            val c=items.first()
                            val many=items.size>1
                            val exam=items.any{it.exam}
                            val accent=if(exam)colors.error else courseInk(if(c.color==0)c.name.hashCode() else c.color)
                            val span=block.bottom-block.top+1
                            val lines=(span*52-9)/14
                            val detail=when{
                                many->items.joinToString(" / "){it.name}
                                c.place.isNotBlank()->c.place
                                else->clock(c.start)
                            }
                            Column(Modifier.offset(y=height*block.top).height(height*span).fillMaxWidth()
                                .padding(1.dp).clip(RoundedCornerShape(7.dp)).background(accent.copy(alpha=if(dark).19f else .13f))
                                .clickable{if(many)u.atDate(day) else u.open(Dest.COURSE_INFO,c.id,day)}
                                .semantics{contentDescription=weekName(day)+items.joinToString("，"){
                                    (if(it.exam)"考试 " else "")+it.name+" "+clock(it.start)+" 至 "+clock(it.end)+" "+it.place
                                }}.padding(horizontal=2.dp,vertical=4.dp),horizontalAlignment=Alignment.CenterHorizontally){
                                Text(when{
                                    many->if(exam)"含考 ${items.size}" else "共 ${items.size} 项"
                                    exam->"考 · "+c.name
                                    else->c.name
                                },fontSize=12.sp,lineHeight=14.sp,color=accent,fontWeight=FontWeight.Bold,textAlign=TextAlign.Center,
                                    maxLines=if(many)1 else maxOf(1,lines-2),overflow=TextOverflow.Ellipsis)
                                Text(detail,fontSize=11.sp,lineHeight=14.sp,color=colors.onSurface,textAlign=TextAlign.Center,
                                    maxLines=if(many)lines-1 else 2,overflow=TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable internal fun ExamAgenda(u:Hub,s:AcademicSnapshot){
    val d=u.d
    val local=remember(d.courses){d.courses.filter{it.exam && it.meets(it.onDay,d.term)}.sortedWith(compareBy({it.onDay},{it.start}))}
    val outstanding=remember(local,s){
        s.exams.filter{r->local.none{c->c.onDay==r.onDay && c.start==r.start && c.end==r.end && c.name==r.name &&
            (c.place==r.place || r.place.isBlank()) && (c.memo==r.memo || "座位" !in r.memo)}}
    }
    val (next,past)=local.partition{time(it.onDay,it.end)>u.tick}
    PageList("考试安排",u::back,actions={
        if(s.linked)IconTap(R.drawable.ic_refresh_cw,"刷新教务"){
            u.work("正在查询考试"){u.toast(u.app.academic.refresh())}
        }
        IconTap(R.drawable.ic_plus,"添加考试"){u.push(Route(Dest.COURSE,day=u.selectedDay,course=Course(exam=true,onDay=u.selectedDay,color=2)))}
    }){
        item{
            Sheet{
                Lead("待考 ${next.size} 场 · 时间待核对 ${s.unscheduled.size} 项")
                if(s.linked){
                    Note(when{
                        s.examTime==0L->"尚未成功获取考务数据"
                        s.expired || s.examTime!=s.attempt->"考务未更新，最近成功 "+timestamp(s.examTime)
                        else->"${s.term} · 教务已排 ${s.exams.size} 场 · "+timestamp(s.examTime)
                    })
                    if(s.issue.isNotBlank())Note(s.issue,color=colors.error)
                    if(s.examTime>0 && s.examTime==s.attempt && s.exams.isEmpty() && s.unscheduled.isEmpty())
                        Note("本学期考务返回了空列表。请核对学期及学校发布时间。")
                }else Note("登录本科教务后自动同步考试时间、考场和座位。")
                LinkButton(if(s.linked)"核对教务考试" else "登录学校账号"){u.open(Dest.ACADEMIC,id="exam-review")}
            }
        }
        if(outstanding.isNotEmpty())item{Heading("教务已排 · 与本机课表不同")}
        items(outstanding){c->
            Sheet(onTap={u.open(Dest.ACADEMIC,id="exam-review")}){
                Lead(c.name)
                Body("${date(c.onDay)}  ${clock(c.start)}–${clock(c.end)}")
                Note(listOf(c.where,c.memo).filter{it.isNotBlank()}.joinToString(" · "))
            }
        }
        for((heading,events) in listOf("即将考试" to next,"已经结束" to past.asReversed())){
            if(events.isNotEmpty())item{Heading(heading)}
            items(events){c->
                Sheet(onTap={u.open(Dest.COURSE_INFO,c.id,c.onDay)}){
                    Note("${date(c.onDay)}  ${weekName(c.onDay)}  ${clock(c.start)}–${clock(c.end)}")
                    Lead(c.name)
                    Body(c.where.ifBlank{"考场待定"})
                    if(c.memo.isNotBlank())Note(c.memo)
                    if(c.id in s.reviewLocal)Note("校方安排有变化，请核对",color=colors.error)
                    if(d.conflicts(c).isNotEmpty())Note("与其他安排冲突",color=colors.error)
                }
            }
            if(heading=="即将考试" && s.unscheduled.isNotEmpty()){
                item{Heading("待排或时间需核对")}
                items(s.unscheduled){name->Sheet{Body(name)}}
            }
        }
    }
}
