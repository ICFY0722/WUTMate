package cn.wutmate.domain

import kotlinx.serialization.encodeToString

data class Alert(
    val key:String, val group:String, val ref:String, val at:Long, val type:Channel,
    val title:String, val detail:String, val rule:AlertRule, val task:Boolean=false, val retry:Int=0
)
fun Notice.channel():Channel = when {
    info.topic==Topic.CHANGE -> Channel.CHANGE
    info.important -> Channel.IMPORTANT
    else -> Channel.NORMAL
}
fun Data.ruleFor(id:String,kind:Channel):AlertRule {
    val def=reminders.rule(kind)
    return when(kind){
        Channel.LESSON,Channel.EXAM->courses.firstOrNull{it.id==id}?.rule?:def
        Channel.TASK->todos.firstOrNull{it.id==id}?.rule?:def
        else->messages.firstOrNull{it.id==id}?.let { it.rule?:reminders.topics[it.info.topic] }?:def
    }
}
fun QuietWindow.contains(at:Long):Boolean {
    if(!enabled) return false
    val m=minute(at)
    val day=today(at)
    if(start==end)return false
    if(start<end) return m in start until end && weekday(day) in days
    return (m>=start && weekday(day) in days)||(m<end && weekday(day-1) in days)
}
fun Data.delivery(a:Alert,at:Long):Sound {
    val original=a.rule.sound
    if(original==Sound.OFF || original==Sound.QUIET)return original
    val quiet=reminders
    if(quiet.exception && a.type in setOf(Channel.IMPORTANT,Channel.CHANGE,Channel.EXAM))return original
    val period=classes(today(at)).any { minute(at) in it.start until it.end && if(it.exam)quiet.inExam else quiet.inClass }
    if(period || quiet.windows.any{it.contains(at)})return quiet.gentle
    return original
}
fun AlertRule.ok():Boolean = early.size<=16 && early.all{it in 0..525600} && clocks.size<=16 && clocks.all{it in 0..1439} &&
    instants.size<=16 && instants.all{ it in 1..4_133_980_800_000L } && every in 1..10080 && repeats in 0..12 &&
    importance in 2..4 && lock in 0..2 && vibration in 0..2
fun AlertRule.describe():String {
    if(sound==Sound.OFF)return sound.label
    val parts=buildList {
        if(immediate)add("立即")
        if(early.isNotEmpty())add(early.sortedDescending().joinToString("、"){ if(it==0)"到点" else "提前"+durationLabel(it*MINUTE) })
        if(clocks.isNotEmpty())add(clocks.sorted().joinToString("、"){clock(it)})
        if(instants.isNotEmpty())add("指定 ${instants.size} 个时间")
        if(repeats>0)add("每 $every 分钟再提醒，共 $repeats 次")
    }
    return sound.label+" · "+parts.joinToString(" · ").ifEmpty { "还没有设置提醒时间" }
}

/** Compute from immutable source records, never from stale PendingIntent text. Only the nearest
 * future alarm is registered with Android. A retained ledger prevents boot/time-change duplicates. */
fun Data.alerts(at:Long,grace:Long=30*MINUTE,nearestOnly:Boolean=false):List<Alert> {
    val result=mutableListOf<Alert>()
    var future:Alert?=null
    val today=today(at)
    val since=at-grace
    val sent=alarm.sent;val ignored=alarm.ignored
    fun add(group:String,ref:String,deadline:Long,created:Long,kind:Channel,title:String,detail:String,
            rule:AlertRule,day:Long?=null,explicit:List<Long>?=null) {
        if(rule.sound==Sound.OFF || !rule.ok() || group in ignored)return
        val ts=explicit?:buildSet {
            if(rule.immediate && created>0)add(created)
            if(deadline>0)rule.early.forEach { add(deadline-it*MINUTE) }
            if(day!=null)rule.clocks.forEach { add(time(day,it)) }
            addAll(rule.instants)
        }.toList()
        for(base in ts){
            if(base<=0 || (created>0 && base<created && explicit==null))continue
            val root="$group@$base"
            // Fixed instants and creation alerts belong to the task itself.
            // A changed deadline must not turn an old receipt into a new alert.
            val fixed=kind==Channel.TASK && explicit==null &&
                (rule.immediate && base==created || base in rule.instants)
            val receipt=if(fixed)"once:$ref@$base"else root
            if(root in ignored || receipt in ignored)continue
            for(i in 0..rule.repeats){
                val trigger=base+i*rule.every*MINUTE
                if(trigger<since)continue
                if(nearestOnly && trigger>at && trigger>=(future?.at?:Long.MAX_VALUE))break
                val key="$receipt/$i"
                if(key in sent || (fixed && "$root/$i" in sent))continue
                if(kind==Channel.LESSON || kind==Channel.EXAM) {
                    if(deadline>0 && (trigger>deadline || at>deadline+5*MINUTE) && base<=deadline)continue
                }
                val event=Alert(key,root,ref,trigger,kind,title,detail,rule,kind==Channel.TASK,i)
                if(nearestOnly && trigger>at)future=event else result+=event
            }
        }
    }
    for(t in todos) {
        if(t.done)continue
        val baseRule=t.rule?:reminders.rule(Channel.TASK)
        val completed=t.completions.lastOrNull()?.takeIf{ t.previousDue.isNotEmpty() }
        val start=if(completed==null)t.created else maxOf(t.created,completed+1)
        val rule=if(completed!=null && baseRule.immediate)baseRule.copy(immediate=false)else baseRule
        val detail=if(t.due>0) "截止 ${whenText(t.due,today)}" else "打开理小伴查看这项待办"
        val day=if(t.due>0)today(t.due)else null
        add("t:${t.id}:${t.due}",t.id,t.due,start,Channel.TASK,t.title,detail,rule,day)
        if(day==null && rule.clocks.isNotEmpty())for(i in today..today+1) {
            add("daily:${t.id}",t.id,0,0,Channel.TASK,t.title,detail,rule,explicit=rule.clocks.map{time(i,it)}.filter { it>=start })
        }
    }
    for(c in courses) {
        val type=if(c.exam)Channel.EXAM else Channel.LESSON
        val rule=c.rule?:reminders.rule(type)
        if(rule.sound==Sound.OFF)continue
        val days=c.days(term).filter { it>=today-1 }
        val byDate=rule.copy(instants=emptyList())
        val earliestOffset=minOf(c.start-(rule.early.maxOrNull()?:0),rule.clocks.minOrNull()?:1440)
        for(d in days) {
            val start=time(d,c.start)
            if(nearestOnly && time(d,earliestOffset)>=(future?.at?:Long.MAX_VALUE))break
            val info="${dayTitle(d,today)} ${c.span}  ${c.where}".trim()
            add("c:${c.id}:$start",c.id,start,0,type,c.name,info,byDate,d)
        }
        if(days.isNotEmpty() && rule.instants.isNotEmpty())add("cd:${c.id}",c.id,0,0,type,c.name,c.where,rule,explicit=rule.instants)
    }
    val normal=mutableListOf<Notice>()
    for(n in messages) {
        if(n.archived)continue
        val type=n.channel()
        val custom=n.rule?:reminders.topics[n.info.topic]
        val rule=custom?:reminders.rule(type)
        if(type==Channel.NORMAL && custom==null && !n.read)normal+=n
        if(n.read && custom==null) continue
        if(type==Channel.NORMAL && custom==null && !rule.immediate && rule.early.isEmpty() && rule.instants.isEmpty())continue
        val ts=if(n.info.deadline>0)today(n.info.deadline)else today(n.received)
        add("n:${n.id}",n.id,n.info.deadline,n.received,type,n.info.headline,n.info.summary,if(type==Channel.NORMAL&&custom==null) rule.copy(clocks=emptyList())else rule,ts)
    }
    for(d in today-1..today+1) {
        for(type in listOf(Channel.NORMAL,Channel.BRIEF,Channel.TOMORROW)){
            val rule=reminders.rule(type)
            val t=rule.clocks.map {time(d,it)}.filter { clock-> type!=Channel.NORMAL || normal.any { it.received<=clock && it.received>clock-DAY } }
            if(t.isEmpty())continue
            val desc=when(type) {
                Channel.BRIEF->brief(d,at)
                Channel.TOMORROW->brief(d+1,at)
                else->"有 ${normal.count{it.received>at-DAY}} 条近期未读消息"
            }
            if(type!=Channel.NORMAL && courses.isEmpty() && messages.isEmpty() && todos.isEmpty())continue
            add("s:$type","",0,0,type,type.label,desc,rule,explicit=t)
        }
    }
    alarm.snoozed.forEach { s->
        if(s.basis.isNotEmpty() && s.basis!=snoozeBasis(s.ref,s.channel))return@forEach
        val rule=ruleFor(s.ref,s.channel)
        if(s.channel==Channel.TASK && !todos.any { it.id==s.ref && !it.done })return@forEach
        if(s.channel in setOf(Channel.LESSON,Channel.EXAM) && !courses.any { it.id==s.ref })return@forEach
        if(s.channel in setOf(Channel.IMPORTANT,Channel.NORMAL,Channel.CHANGE) && s.ref.isNotEmpty() && !messages.any { it.id==s.ref && !it.archived })return@forEach
        add("z:${s.id}",s.ref,0,0,s.channel,s.title,s.detail,rule.copy(repeats=0),explicit=listOf(s.at))
    }
    future?.let{result+=it}
    // Keep coincident rule keys. Android posts once per reference, then acknowledges all of them.
    return result.distinctBy { it.key }.sortedBy { it.at }
}

fun Data.deliveryState(due:List<Alert>,at:Long,upcoming:Long,problem:String=""):Data {
    val ledger=alarm.sent.filterValues{it>=at-8*DAY}+due.associate{ it.key to at }
    val completed=due.mapTo(hashSetOf()){it.group}
    val keep=alarm.snoozed.filter {s->
        s.at>=at-30*MINUTE && "z:${s.id}@${s.at}" !in completed &&
            (s.basis.isBlank() || snoozeBasis(s.ref,s.channel)==s.basis)
    }
    return copy(alarm=alarm.copy(sent=ledger,snoozed=keep,next=upcoming,
        last=if(due.isEmpty())alarm.last else at,problem=problem))
}
internal fun Data.snoozeBasis(id:String,c:Channel):String=when {
    id.isEmpty()->c.name
    // Enum.hashCode() is process-local. A reboot must not invalidate a valid snooze.
    c==Channel.TASK->todos.find{it.id==id&&!it.done}?.let{
        stableHash("${it.due}/${it.completions.size}/${codec.encodeToString(ruleFor(id,c))}")
    }?:"removed"
    c in listOf(Channel.LESSON,Channel.EXAM)->courses.find{it.id==id}?.let{
        stableHash(codec.encodeToString(it)+codec.encodeToString(term)+codec.encodeToString(ruleFor(id,c)))
    }?:"removed"
    else->messages.find{it.id==id&&!it.archived}?.let{
        stableHash("${it.info.deadline}/${codec.encodeToString(ruleFor(id,c))}")
    }?:"removed"
}
internal fun Data.acceptAction(ref:String,channel:Channel,key:String,group:String,basis:String):Boolean {
    if(key !in alarm.sent || group in alarm.ignored || key.substringBeforeLast('/') in alarm.ignored)return false
    if(basis=="removed" || basis!=snoozeBasis(ref,channel))return false
    return ruleFor(ref,channel).sound!=Sound.OFF
}

internal fun AlarmBook.ignore(group:String,key:String,at:Long):AlarmBook {
    val root=key.substringBeforeLast('/')
    val entries=if(root==group)mapOf(group to at)else mapOf(group to at,root to at)
    return copy(ignored=ignored+entries)
}

fun Data.snooze(alert:Alert,at:Long,minutes:Int=reminders.snooze):Data {
    val entry=Snooze(key=alert.group,at=at+minutes*MINUTE,ref=alert.ref,channel=alert.type,title=alert.title,detail=alert.detail,basis=snoozeBasis(alert.ref,alert.type))
    return copy(alarm=alarm.ignore(alert.group,alert.key,at).copy(snoozed=alarm.snoozed.filterNot { it.key==alert.group }+entry))
}
