package cn.wutmate.domain

import kotlinx.serialization.json.*
import kotlin.math.max
import kotlin.math.min

/** A proposal is only produced from the user's own command. Never parse model output as a command. */
data class Answer(
    val text:String, val refs:List<String> = emptyList(), val draft:Todo?=null,
    val previous:Todo?=null, val replacement:Todo?=null
)
data class Evidence(val ref:String,val line:String)
fun Data.sourceTitle(key:String):String? {
    val id=key.substringAfter(':')
    return when(key.substringBefore(':')) {
        "t"->todos.find{it.id==id}?.let{"待办 · "+it.title}
        "n"->messages.find{it.id==id}?.let{"原文 · "+it.info.headline}
        "c"->courses.find{it.id==id}?.let{(if(it.exam)"考试 · " else "课程 · ")+it.name}
        "p"->"个人档案"
        "d"->id.toLongOrNull()?.takeIf{it in 1..48000L}?.let{shortDate(it)+"课表"}
        else->null
    }
}
internal fun String.folded()=lowercase().replace("高等数学","高数").replace("大学英语","大英").replace("线性代数","线代")
    .replace(Regex("""[\s（）()·!?，,。？！]"""),"")
private fun String.fits(word:String)=word.isBlank()||folded().contains(word.folded())
private fun milestone(t:Todo,day:Long)=(if(t.due>0)whenText(t.due,day) else "无截止时间")+"  "+t.title
private fun Notice.item()=Evidence("n:$id",shortDate(today(at))+"  "+info.headline)
private fun Event.item()=Evidence("c:${course.id}",shortDate(day)+"  "+course.span+"  "+course.name+
    if(course.where.isBlank())"" else " · "+course.where)
private fun listing(title:String,entries:List<Evidence>,limit:Int=7):Answer {
    val rows=entries.distinctBy{it.ref}.take(limit)
    val suffix=if(entries.size>limit)"\n这里只列出前 $limit 项。"else ""
    return Answer(title+"\n"+rows.joinToString("\n"){it.line}+suffix,rows.map{it.ref})
}

fun Data.todayEvidence(day:Long,at:Long):List<Evidence> = buildList {
    classes(day).filter { time(day,it.end)>at }.forEach{ add(Event(it,day).item()) }
    pending().filter { it.belongs(day) || it.due in 1..<at }.forEach{ add(Evidence("t:"+it.id,milestone(it,day))) }
    messages.filter { !it.archived && !it.read && (it.info.important || today(it.received)==day) }.forEach{add(it.item())}
}
private fun Data.searchEvidence(q:String,at:Long):List<Evidence> {
    val s=q.folded()
    val words=s.windowed(2).filterNot{it in setOf("什么","今天","我的","有没有","通知","消息","还有","怎么","哪里","明天","安排","哪些")}.distinct()
    if(words.isEmpty())return emptyList()
    val items=sequence {
        for(t in pending())yield(Evidence("t:"+t.id,milestone(t,today(at))))
        for(c in courses)yield(Evidence("c:"+c.id,"${c.name}  ${c.span}  ${c.teacher}  ${c.where}"))
        for(n in messages) if(!n.archived) yield(Evidence("n:"+n.id,shortDate(today(n.at))+"  "+n.info.summary))
    }
    return items.map { e->val line=e.line.folded();e to words.count { it in line } }
        .filter{it.second>0}.sortedByDescending{it.second}.take(12).map{it.first}.toList()
}

private fun Data.reminderCommand(q:String,at:Long):Answer? {
    val early=Regex("""提前\s*([0-9一二两三四五六七八九十零]{1,5})\s*(分钟|小时|天)""").find(q)
    if(early!=null && q.anyOf("响铃","提醒","闹钟","振动","静默","改成","修改")) {
        val n=chineseNumber(early.groupValues[1])?:return Answer("请把提前量写成分钟、小时或天。")
        val delay=n*when(early.groupValues[2]){"小时"->60;"天"->1440;else->1}
        if(delay !in 1..525600)return Answer("请把提前量设在 1 分钟到 365 天内。")
        val tasks=pending()
        val named=tasks.filter{it.title.isNotBlank() && q.contains(it.title,true)}
        val ref=chat.lastOrNull { !it.user }?.links.orEmpty().filter{it.startsWith("t:")}.distinct().singleOrNull()
        val focus=when {
            named.isNotEmpty()->named.singleOrNull()
            ref!=null && q.anyOf("这项","这个","刚才","上面","它")->tasks.find { "t:"+it.id==ref }
            else->tasks.singleOrNull()
        }
        if(focus==null)return if(tasks.isEmpty())Answer("现在没有待处理的任务。")
        else listing("请在指令中写出完整的任务名，或点开下方任务设置提醒。",tasks.map{Evidence("t:"+it.id,it.title)},4)
        val refs=listOf("t:"+focus.id)
        if(focus.due<=0)return Answer("“${focus.title}”还没有截止时间。请先补充日期和时间。",refs)
        val alert=focus.due-delay*MINUTE
        if(alert<=at)return Answer("这个提前时间已经过去了。可以打开待办选择更晚的时间。",refs)
        val current=focus.rule?:reminders.rule(Channel.TASK)
        val sound=when{
            q.anyOf("静默","静音")->Sound.QUIET
            q.contains("振动")&&q.contains("响铃")->Sound.BOTH
            q.contains("振动")->Sound.VIBRATE
            q.contains("响铃")->Sound.RING
            current.sound==Sound.OFF->Sound.BOTH
            else->current.sound
        }
        val updated=focus.copy(rule=current.copy(early=listOf(delay),sound=sound),updated=at)
        return Answer("将“${focus.title}”的提前提醒改为${early.value}，${sound.label}。下次为 ${timestamp(alert)}。保留其他指定时间和重复规则，确认前不会修改。",refs,previous=focus,replacement=updated)
    }
    if(!q.anyOf("提醒我","帮我添加","新增待办","添加待办","帮我记","新建待办"))return null
    val parsed=parseMoment(q,at)
    val name=q.replace(parsed.evidence,"").replace(Regex("请帮我|请在|帮我添加|新建待办|新增待办|添加待办|帮我记得|帮我记|提醒我|帮我|^请|^在"),"")
        .trim(' ','，',',','。','！','!',':','：','？','?').take(160)
    if(parsed.at<=at || parsed.uncertain || name.length<2)
        return Answer("请写清要做的事和未来的具体时间，比如“提醒我明天晚上八点交作业”。我还没有创建待办。")
    val same=pending().find { it.title==name && it.due==parsed.at }
    if(same!=null)return Answer("已经有同名、同时间的待办，保留原记录。",listOf("t:"+same.id))
    val rule=reminders.rule(Channel.TASK)
    val t=Todo(title=name,due=parsed.at,created=at,rule=rule.copy(early=listOf(0),immediate=false,clocks=emptyList(),instants=emptyList()))
    return Answer("${timestamp(t.due)}  $name\n已准备到时提醒草稿，方式为${rule.sound.label}。请核对后保存。",listOf("t:"+t.id),draft=t)
}

private fun Data.queryWord(q:String):String {
    val known=courses.map{it.name.folded()}.filter{it.length>=2&&it in q.folded()}.maxByOrNull { it.length }
    if(known!=null)return known
    return q.folded().replace(Regex("搜一下|查一下|查查|帮我|帮忙|请问|最近|接下来|近期|还有没有|有没有|下一个|下次|什么时候|在哪里|去哪|在哪|几点|开始|期中|期末|我|明天|今天|后天|本周|这周|下周|考试|测验|考什么|的|安排|吗|有|要|科目|课表|上课|什么|哪些|了|时间|地点|教室|老师|是否|一场"),"")
}
private fun Data.reviewPlan(q:String,at:Long,order:List<String>):Answer {
    val day=today(at)
    val first=if(q.anyOf("下一周","下周","下星期"))monday(day)+7 else day
    val subjects=buildList {
        upcoming(at,true,10).forEach{add(Evidence("c:"+it.course.id,it.course.name))}
        pending().filter{it.due==0L||today(it.due)>=first}.take(10).forEach{add(Evidence("t:"+it.id,it.title))}
        for(i in first..first+6)classes(i).forEach{add(Evidence("c:"+it.id,it.name))}
    }.distinctBy{it.line}.sortedBy {order.indexOf(it.ref).takeIf {n->n>=0}?:Int.MAX_VALUE}
    if(subjects.isEmpty())return Answer("还没有可以据此安排复习的考试、课程或待办。添加后再来，我会避开课表时段。",listOf("d:$first"))
    val refs=linkedSetOf<String>()
    val rows=mutableListOf<String>()
    for(i in first..first+6) {
        val earliest=if(day==i)max(510,minute(at)+10)else 510
        val slot=free(i,earliest,1290,50).maxByOrNull {it.end-it.start}?:continue
        val start=slot.start+min(10,slot.end-slot.start-50)
        val valid=subjects.filter {e->
            if(e.ref.startsWith("t:"))todos.firstOrNull{"t:"+it.id==e.ref}?.due?.let{it==0L||it>=time(i,start+50)}==true
            else courses.firstOrNull{"c:"+it.id==e.ref}?.let{!it.exam||time(it.onDay,it.start)>=time(i,start+50)}==true
        }
        if(valid.isEmpty())continue
        val item=valid[rows.size%valid.size]
        refs+=item.ref
        rows+="${shortDate(i)} ${weekName(i)}  ${Period(start,start+50).span}\n${item.line} · "+listOf("梳理重点","练习与自测","整理错题")[rows.size%3]
    }
    if(rows.isEmpty())return Answer("这七天没有找到合适的考前或截止前连续 50 分钟。请核对课表和截止日期。",listOf("d:$first"))
    return Answer("建议每次专注 50 分钟，已避开课表中的课程和考试。只供参考，未写入日程。\n\n"+rows.joinToString("\n\n"),refs.toList()+"d:$first")
}

/** Exact dates, times and original text always originate on the device. */
fun Data.answer(raw:String,at:Long=now(),order:List<String> = emptyList()):Answer {
    val q=cleanText(raw).take(600)
    val base=today(at)
    val day=readDay(q,at)?:base
    val name=dayTitle(day,base)
    if(q.anyOf("删除","全选","清空","批量","标记完成","全部完成","改课表","取消课程")||risky(q))
        return Answer("我没有更改数据。请打开相应记录，逐项核对后操作。")
    reminderCommand(q,at)?.let{return it}
    if(q.anyOf("复习","学习计划","备考计划"))return reviewPlan(q,at,order)
    if(q.anyOf("资料","档案","我的班级","我的年级","我的专业","我的兴趣","我在哪个校区","我的目标","我是谁","我的学校")) {
        val p=profile
        return Answer(listOf(p.nickname,p.school,p.campus,p.grade,p.major,p.group,p.interests.joinToString("、"),p.goals).filter{it.isNotBlank()}.joinToString("\n"),listOf("p:"))
    }
    if(q.anyOf("调课","停课","换课","补课","课程变动","改课","换教室")) {
        val start=if(q.anyOf("这周","本周","本星期")) monday(base) else base-6
        val rows=messages.filter{today(it.at) in start..base && (it.info.topic==Topic.CHANGE||it.info.change.isNotBlank())}.map{it.item()}
        return if(rows.isEmpty())Answer("${shortDate(start)}至今，已收录的消息里没有找到课程变动。请留意尚未接入的渠道。")
        else listing("查到 ${rows.size} 条课程变动。请打开原文核对，通知不会直接改课表。",rows)
    }
    if(q.anyOf("考试","测验","期末","期中","考什么")) {
        val word=queryWord(q)
        val rows=upcoming(at,true,128).filter { it.course.name.fits(word) && (readDay(q,at)==null||it.day==day) &&
            (!q.anyOf("这周","本周")||monday(it.day)==monday(base)) && ("下周" !in q||monday(it.day)==monday(base)+7) }.map{it.item()}
        val notes=messages.filter{!it.archived && it.info.topic==Topic.EXAM && it.text.fits(word) && today(it.at)>=base-30}.take(4).map{it.item()}
        val prefix=if(rows.isEmpty())"课表里没有找到匹配的考试。" else "已录入的考试按时间列在下面。"
        val warning=if(notes.isEmpty())""else "另附近期考试消息，时间以原文为准。"
        return if(rows.isEmpty()&&notes.isEmpty())Answer(prefix+"这不能排除尚未录入的安排。",listOf("d:$day")) else listing(prefix+warning,rows+notes)
    }
    if(q.anyOf("空","健身","锻炼","跑步","运动","自习","没课")) {
        val exercise=q.anyOf("健身","跑步","锻炼","运动")
        val start=when{q.contains("下午")->840;q.anyOf("晚上","晚间","今晚","明晚")->1080;else->480}
        val end=when{q.anyOf("上午","早上")->720;"下午" in q->1080;else->1320}
        val ranges=free(day,max(start,if(day==base)minute(at)+5 else 0),end,if(exercise)60 else 30)
        val line=when {
            courses.isEmpty()->"还没有课表，暂时不能确认$name 的空闲时间。"
            ranges.isEmpty()->"按现有课表，$name 的指定时段没有找到连续 ${if(exercise)60 else 30} 分钟。"
            exercise->ranges.first().let{"建议 $name ${Period(it.start,it.start+60).span} 去运动。"}
            else->"$name 这些时间没有已录入的课或考试：\n"+ranges.joinToString("、"){it.span}
        }
        return Answer(line+if(courses.isEmpty())""else "\n请另行考虑路程和课外安排。",listOf("d:$day"))
    }
    if(q.anyOf("任务","待办","作业","没完成","未完成","要交","逾期","到期")) {
        val tasks=pending().filter { t->when {
            "逾期" in q -> t.due in 1..<at
            q.anyOf("本周","这周")->t.due>0 && monday(today(t.due))==monday(base)
            q.anyOf("下周","下星期")->t.due>0 && monday(today(t.due))==monday(base)+7
            readDay(q,at)!=null->t.belongs(day) || day==base && t.due in 1..<at
            else->true
        }}
        return if(tasks.isEmpty())Answer("没有找到符合条件的未完成待办。未确认的消息可能还没有转成任务。")
        else listing("还有 ${tasks.size} 项未完成"+(if(day==base&&tasks.any{it.due in 1..<at})"（含逾期）"else "")+"。",tasks.map{Evidence("t:"+it.id,milestone(it,base))})
    }
    if(q.anyOf("错过","未读","有关","相关","重要通知","重要消息","消息","通知")) {
        val missed=q.anyOf("错过","未读","遗漏","漏看")
        val important=q.anyOf("错过","重要","遗漏","漏看")
        val relevant=q.anyOf("有关","相关","适合我")
        val rows=messages.filter{!it.archived && (!missed||!it.read) && (!important||it.info.important) &&
            (!relevant||it.info.related==true||it.pinned) && (!q.anyOf("最近","近期","错过")||today(it.received)>=base-6) &&
            (readDay(q,at)==null||today(it.received)==day)}.sortedByDescending{it.pinned}.map{it.item()}
        val explanation=when {missed->"按尚未阅读的记录筛选。";relevant->"按档案、课程和个人关注项筛选。";else->"只查询已收录的消息。"}
        return if(rows.isEmpty())Answer(explanation+"没有找到匹配的记录。")else listing(explanation+"找到 ${rows.size} 条。",rows)
    }
    val early=q.anyOf("早八","早8","八点有课","8点有课","八点上课","8点上课")
    if(early||q.anyOf("有课","上课","哪节课","什么课","哪些课","课程","课表","明天安排","今天安排","课吗","几节课")) {
        val next="下一节" in q
        val rows=if(next)upcoming(at,false,1).map{it.item()}else classes(day).filter{!early || it.start in 420..509}.map{Event(it,day).item()}
        if(rows.isEmpty())return Answer(when{
            courses.isEmpty()->"还没有录入课表，不能判断是否有课。"
            next->"已录入课表中没有接下来的课程。"
            early->"按现有课表，$name 没有早八（07:00 至 08:29 开始）。"
            else->"按现有课表，$name 没有课程或考试。"
        },listOf("d:$day"))
        return listing(if(next)"下一节安排"else if(early)"有，$name 需要早起。"else "$name 的课表",rows)
    }
    val matches=searchEvidence(q,at).sortedBy{order.indexOf(it.ref).takeIf{idx->idx>=0}?:Int.MAX_VALUE}
    return if(matches.isNotEmpty()) listing("找到了这些可能相关的本机记录，请打开来源核对。",matches,4)
    else Answer("本机记录里没有找到可靠依据。试试问某天的课、未完成任务、考试或最近通知，也可以让我安排复习。")
}

fun Data.evidenceFor(q:String,op:Operation,at:Long):List<Evidence> = when(op) {
    Operation.BRIEF->todayEvidence(today(at),at)
    Operation.PLAN->answer(q,at).refs.mapNotNull{ k->if(k.startsWith("d:"))null else sourceTitle(k)?.let{Evidence(k,it)}}
    else->searchEvidence(q,at).ifEmpty { answer(q,at).refs.mapNotNull{k->sourceTitle(k)?.let{Evidence(k,it)}} }
}.filterNot{risky(it.line)}.distinctBy{it.ref}.take(10)

/** Only an array of existing 1-based indexes can affect the presentation order. */
fun checkedOrder(raw:String,entries:List<Evidence>):List<Evidence>? {
    if(raw.length !in 3..160)return null
    val array=runCatching{Json.parseToJsonElement(raw.trim()) as? JsonArray}.getOrNull()?:return null
    val indexes=array.map { (it as? JsonPrimitive)?.takeIf {v->!v.isString}?.intOrNull?:return null }
    if(indexes.isEmpty()||indexes.distinct().size!=indexes.size||indexes.any{it !in 1..entries.size})return null
    return indexes.map {entries[it-1]}
}
