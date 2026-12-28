package cn.wutmate.domain

import java.time.*
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

val campusZone: ZoneId = ZoneId.of("Asia/Shanghai")
val weekdayNames = listOf("一","二","三","四","五","六","日")
fun atTime(ms: Long) = Instant.ofEpochMilli(ms).atZone(campusZone)
fun today(ms: Long = now()) = atTime(ms).toLocalDate().toEpochDay()
fun minute(ms: Long) = atTime(ms).toLocalTime().toSecondOfDay() / 60
fun date(day: Long): LocalDate = LocalDate.ofEpochDay(day)
fun time(day: Long, minutes: Int) = date(day).atStartOfDay(campusZone).plusMinutes(minutes.toLong()).toInstant().toEpochMilli()
fun weekday(day: Long) = date(day).dayOfWeek.value
fun monday(day: Long) = day - weekday(day) + 1
fun weekName(day: Long) = "周" + weekdayNames[weekday(day)-1]
fun shortDate(day: Long):String = date(day).let { "${it.monthValue}月${it.dayOfMonth}日" }
fun dayTitle(day: Long, base: Long = today()) = when(day-base) {
    0L -> "今天"; 1L -> "明天"; 2L -> "后天"; -1L -> "昨天"
    else -> if (date(day).year != date(base).year) date(day).toString() else shortDate(day)
}
fun clock(m: Int) = String.format(Locale.ROOT, "%02d:%02d",m/60,m%60)
fun whenText(ms: Long, base: Long = today()) = if(ms<=0) "未设置时间" else "${dayTitle(today(ms),base)} ${clock(minute(ms))}"
fun timestamp(ms: Long): String = if(ms<=0) "暂无记录" else atTime(ms).format(DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm"))
fun durationLabel(delta: Long):String {
    val n = (delta.coerceAtLeast(0) + MINUTE - 1) / MINUTE
    return when {
        n >= 1440 -> "${n/1440} 天" + if(n%1440>=60) " ${n%1440/60} 小时" else ""
        n >= 60 -> "${n/60} 小时" + if(n%60>0) " ${n%60} 分钟" else ""
        else -> "$n 分钟"
    }
}
fun parseClock(raw: String): Int? {
    val m = Regex("""(\d{1,2})[:：](\d{1,2})""").matchEntire(raw.trim()) ?: return null
    val h=m.groupValues[1].toInt(); val n=m.groupValues[2].toInt()
    return (h*60+n).takeIf { h in 0..23 && n in 0..59 }
}
fun parseDay(raw:String):Long? = runCatching { LocalDate.parse(raw.trim()).toEpochDay().takeIf { date(it).year in 1971..2100 } }.getOrNull()
fun String.words() = split(Regex("[\\n,，、;；\\s]+")).map(String::trim).filter(String::isNotBlank).distinct()
fun List<Int>.ranges():String {
    val sorted = distinct().sorted()
    val parts = mutableListOf<String>()
    var i = 0
    while (i < sorted.size) {
        val from = sorted[i]
        while (i+1 < sorted.size && sorted[i]+1 == sorted[i+1]) i++
        val last = sorted[i++]
        parts += if (from == last) "$from" else "$from-$last"
    }
    return parts.joinToString(",")
}
fun parseWeeks(s:String, maxWeeks:Int=52, parity:Int=0):List<Int>? {
    val set=sortedSetOf<Int>()
    val normalized=s.replace(Regex("[第周]"),"").replace(Regex("\\s*[-~至～—–]\\s*"),"-")
    for (part in normalized.words()) {
        val bounds=part.split("-")
        val a=bounds.first().toIntOrNull() ?: return null
        val b=bounds.last().toIntOrNull() ?: return null
        if(bounds.size>2 || a !in 1..maxWeeks || b !in a..maxWeeks) return null
        set += (a..b).filter { parity==0 || (it%2==1 && parity==1) || (it%2==0 && parity==2) }
    }
    return set.toList().takeIf { it.isNotEmpty() }
}
fun Term.week(day:Long) = if (monday == 0L) 0 else Math.floorDiv(day-monday,7L).toInt()+1
fun Term.weekLabel(day: Long):String = when {
    monday == 0L -> "设置学期"
    week(day) in 1..weeks -> "第 ${week(day)} 周"
    week(day) < 1 -> "学期未开始"
    else -> "学期已结束"
}
fun Term.ok():Boolean = (monday == 0L || (weekday(monday)==1 && date(monday).year in 1971..2100)) &&
    weeks in 1..52 && slots.size in 1..24 && slots.all { it.start in 0..1438 && it.end in (it.start+1)..1439 } &&
    slots.zipWithNext().all { (a,b) -> a.end <= b.start } && holidays.all { it.key in 1L..48000 && it.value in 0L..48000 }
fun Course.valid(term:Term):Boolean = name.isNotBlank() && name.length<=200 && start in 0..1438 && end in (start+1)..1439 &&
    color in 0..15 && (onDay in 1..48000L || (onDay==0L && !exam && weekday in 1..7 && weeks.isNotEmpty() && weeks.all { it in 1..term.weeks } && term.monday != 0L)) &&
    ((fromSlot==0 && toSlot==0) || (fromSlot in 1..term.slots.size && toSlot in fromSlot..term.slots.size))
fun Course.meets(day:Long, term:Term):Boolean {
    if(day in cancelled) return false
    if(onDay != 0L) return onDay == day
    val dayInTerm = term.holidays[day] ?: day
    return term.monday != 0L && dayInTerm>0L && weekday(dayInTerm)==weekday && term.week(dayInTerm) in weeks
}
fun Course.days(term:Term):List<Long> = if(onDay!=0L) listOf(onDay).filter { meets(it,term) }
else if(term.monday==0L) emptyList()
else (weeks.map { term.monday + 7L*(it-1) + weekday-1 } + term.holidays.keys).distinct().filter { meets(it,term) }.sorted()

val Course.span get() = "${clock(start)}–${clock(end)}"
val Course.where get() = listOf(campus,place).filter { it.isNotBlank() }.joinToString(" · ")
fun Data.classes(day:Long) = courses.filter { it.meets(day,term) }.sortedBy { it.start }
data class Event(val course:Course,val day:Long) {
    val start get() = time(day,course.start)
    val end get() = time(day,course.end)
}
fun Data.upcoming(at:Long, exam:Boolean = false, limit:Int=3):List<Event> {
    val d=today(at)
    return courses.asSequence().filter { it.exam==exam }.flatMap { c ->
        c.days(term).asSequence().filter { it>=d && time(it,c.end)>at }.map { Event(c,it) }
    }.sortedBy { it.start }.take(limit).toList()
}
fun Data.conflicts(c:Course):List<Event> {
    val others=courses.filter { it.id!=c.id && c.start<it.end && c.end>it.start }
    return c.days(term).flatMap { d -> others.filter { it.meets(d,term) }.map { Event(it,d) } }
}
fun Data.free(day:Long, from:Int=480, to:Int=1320, least:Int=30):List<Period> {
    var cursor=from
    val result=mutableListOf<Period>()
    for (c in classes(day)) {
        if (c.start >= to) break
        if (c.start-cursor>=least) result+=Period(cursor,min(to,c.start))
        cursor=max(cursor,c.end)
    }
    if(to-cursor>=least) result+=Period(cursor,to)
    return result
}
val Period.span get() = "${clock(start)}–${clock(end)}"
fun Data.revise(label:String, before:List<Course>, after:List<Course>, source:String="", newTerm:Term?=null):Data {
    val target=newTerm?:term
    require(target.ok()) { "学期或作息格式不正确" }
    require(before.all { it in courses }) { "课表已更新，请重新打开" }
    val updated=courses.filterNot { it in before } + after
    require(updated.map { it.id }.distinct().size == updated.size && updated.all { it.valid(target) }) { "请核对周次、节次、日期和时间，确保已有课程也在新学期范围内" }
    val r=Revision(label=label,before=before,after=after,sourceId=source,oldTerm=if(newTerm!=null) term else null,newTerm=newTerm)
    return copy(term=target,courses=updated,revisions=(listOf(r)+revisions).take(200),
        messages=if(source.isEmpty())messages else messages.map { if(it.id==source) it.copy(scheduleHandled=true) else it })
}
fun Data.updateTerm(t:Term):Data {
    val old=courses.filter { it.fromSlot>0 }
    val changed=old.map { c ->
        require(c.toSlot<=t.slots.size) { "已有课程用到第 ${c.toSlot} 节" }
        c.copy(start=t.slots[c.fromSlot-1].start,end=t.slots[c.toSlot-1].end)
    }
    return revise("调整学期与作息",old,changed,newTerm=t)
}
fun Data.undo(r:Revision):Data {
    val ids=(r.before+r.after).map { it.id }.toSet()
    require(r in revisions && !r.undone && courses.filter { it.id in ids }.toSet()==r.after.toSet() && (r.newTerm==null || r.newTerm==term)) { "该日程后来有改动，请先撤销较新的修改" }
    val restored=courses.filterNot { it.id in ids }+r.before
    require(restored.all { it.valid(r.oldTerm ?: term) }) { "请先处理依赖当前学期的新课" }
    return copy(term=r.oldTerm?:term,courses=restored,revisions=revisions.map { if(it.id==r.id) it.copy(undone=true) else it },
        messages=messages.map { if(it.id==r.sourceId) it.copy(scheduleHandled=false) else it })
}
private fun Todo.stepKey()=if(steps.isEmpty())""else stableHash(codec.encodeToString(steps.map{it.label}))

fun Todo.toggle(at:Long = now()):Todo {
    if(done) return undoDone(at)
    val saved=copy(completions=(completions+at).takeLast(500),updated=at)
    if (repeat==Repeat.NONE || due<=0) return saved.copy(finished=at)
    var d=date(today(due))
    // A short month can clip the date once. Resume the chosen day in the
    // following month. Explicitly moving the deadline establishes a new date.
    val anchor=if(repeat==Repeat.MONTHLY)cycles.lastOrNull()
        ?.takeIf{it.nextDue==due && it.monthDay in 1..31}?.monthDay?:d.dayOfMonth else 0
    do {
        d=when(repeat) {
            Repeat.MONTHLY -> d.plusMonths(1).let { it.withDayOfMonth(min(anchor,it.lengthOfMonth())) }
            Repeat.WEEKLY -> d.plusWeeks(1)
            Repeat.WEEKDAY -> generateSequence(d.plusDays(1)) { it.plusDays(1) }.first { it.dayOfWeek.value<=5 }
            else -> d.plusDays(1)
        }
    } while (time(d.toEpochDay(),minute(due)) <= at)
    val next=time(d.toEpochDay(),minute(due))
    val cycle=TodoCycle(next,anchor,stepKey(),steps.indices.filter{steps[it].done})
    return saved.copy(due=next,previousDue=(previousDue+due).takeLast(500),cycles=(cycles+cycle).takeLast(500),
        steps=steps.map{it.copy(done=false)})
}
fun Todo.undoDone(at:Long=now()):Todo {
    if (completions.isEmpty()) return copy(finished=0,updated=at)
    val undoRepeat=!done && previousDue.isNotEmpty()
    val cycle=cycles.lastOrNull()?.takeIf{undoRepeat}
    val restored=if(cycle!=null && steps.isNotEmpty() && stepKey()==cycle.stepLabels) {
        val checked=cycle.checked.toHashSet()
        steps.mapIndexed{i,s->s.copy(done=i in checked)}
    } else steps
    return copy(finished=0,updated=at,completions=completions.dropLast(1),due=if(undoRepeat)previousDue.last() else due,
        previousDue=if(undoRepeat)previousDue.dropLast(1) else previousDue,
        cycles=if(cycle!=null)cycles.dropLast(1)else cycles,steps=restored)
}
fun Todo.postpone(days:Long, at:Long=now()) = copy(due=(if(due>at)due else at)+days*DAY,updated=at,
    history=(history+"${timestamp(at)} 延期 $days 天").takeLast(80))
fun Todo.belongs(day:Long) = if(due<=0) today(created)==day else today(due)==day
fun List<Todo>.ordered() = sortedWith(compareBy<Todo> { it.done }.thenBy { if(it.due<=0) Long.MAX_VALUE else it.due }.thenByDescending { it.priority })
fun Data.pending()=todos.filterNot { it.done }.ordered()
fun Data.brief(day:Long, at:Long = now()):String {
    val c=classes(day)
    val current=day==today(at)
    val tasks=todos.count { !it.done && (if(it.due==0L)current else today(it.due)==day && it.due>=at) }
    val notes=messages.count { !it.archived && !it.read && it.info.important && (current||today(it.received)==day) }
    val overdue=todos.count { !it.done && it.due in 1 until at }
    val live=c.filter { time(day,it.end)>at }
    val next=live.firstOrNull()
    return buildList {
        if(overdue>0 && current) add("$overdue 项待办已逾期。")
        if(next!=null) {
            val where=when {
                time(day,next.start)<=at->"正在进行"
                next.exam->"考试"
                else->"上课"
            }
            add("${if(current)"还有" else "共"}${live.size} 项日程，${clock(next.start)} ${next.name}${if(where=="正在进行")" 正在进行" else if(next.exam)" 考试" else ""}。")
        } else if(c.isNotEmpty() && current) add("今天的课程和考试已结束。")
        if(tasks>0) add("有 $tasks 项待办。")
        if(notes>0) add("还有 $notes 条重要消息未读。")
        if(current) {
            val tomorrow=todos.count { !it.done && it.due>0 && today(it.due)==day+1 }
            if(tomorrow>0)add("明天有 $tomorrow 项待办到期。")
        }
    }.joinToString("").ifBlank {
        if(courses.isEmpty() && messages.isEmpty() && todos.isEmpty()) "添加课程、待办或导入消息后，这里会汇总你的安排。"
        else dayTitle(day,today(at))+"暂无待处理的安排。"
    }
}
fun Data.suggest(task:Todo, at:Long=now()):Pair<Long,Period>? {
    val start=today(at)
    for(day in start..start+7) {
        if(task.due>0 && today(task.due)<day) break
        val from=if(day==start) max(480,minute(at)+5) else 480
        val until=if(task.due>0 && today(task.due)==day) min(1320,minute(task.due)) else 1320
        val slot=free(day,from,until,30).firstOrNull() ?: continue
        return day to Period(slot.start,min(slot.end,slot.start+60))
    }
    return null
}
