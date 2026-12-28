package cn.wutmate.domain

fun Data.prune(at:Long=now(), clear:Boolean=false):Data {
    val until=at-capture.retainDays*DAY
    val kept=messages.filter { !clear && (it.pinned || capture.retainDays<=0 || it.received>=until) }
    val keepIds=kept.mapTo(hashSetOf()){it.id}
    val expired=messages.asSequence().map { it.id }.filterNot { it in keepIds }.toSet()
    val scrubbed=removeNotices(expired,clear)
    return scrubbed.copy(alarm=scrubbed.alarm.copy(sent=alarm.sent.filterValues { it>at-8*DAY },
        ignored=alarm.ignored.filterValues { it>at-40*DAY },snoozed=alarm.snoozed.filter { it.at>=at-DAY && it.ref !in expired }))
}
fun Data.removeNotices(expired:Set<String>,clear:Boolean=false):Data {
    if(expired.isEmpty()&&!clear)return this
    val kept=messages.filterNot { it.id in expired }
    fun Course.detach()=if(sourceId in expired)copy(sourceId="") else this
    return copy(
        messages=kept.map { if(it.linkedId in expired) it.copy(linkedId="") else it },
        todos=todos.map { t -> if(t.sources.any { it in expired }) t.copy(sources=t.sources-expired) else t },
        courses=courses.map { it.detach() },
        revisions=revisions.map { r->
            if(r.sourceId !in expired && r.before.none { it.sourceId in expired } && r.after.none { it.sourceId in expired }) r
            else r.copy(sourceId=r.sourceId.takeUnless { it in expired }.orEmpty(),
                before=r.before.map { it.detach() },after=r.after.map { it.detach() })
        },
        chat=if(clear) emptyList() else chat.filterNot { q->q.links.any { it.removePrefix("n:") in expired } },
        labels=labels.filterNot { it.id in expired },
        alarm=alarm.copy(snoozed=alarm.snoozed.filterNot { it.ref in expired })
    )
}

fun Data.evaluate():String {
    if(labels.isEmpty()) return "还没有人工标注。请在消息详情标记重要或不重要。"
    val actual=labels.count { it.expected }
    val missed=labels.count { it.expected && !it.predicted }
    val correct=labels.count { it.expected==it.predicted }
    fun ratio(a:Int,b:Int) = if(b==0) "暂无正例" else "%.1f%%".format(java.util.Locale.ROOT,a*100.0/b)
    return "已标注 ${labels.size} 条，其中重要 $actual 条\n准确率 ${ratio(correct,labels.size)} · 召回率 ${ratio(actual-missed,actual)}\n重要消息漏报率 ${ratio(missed,actual)}（$missed 条）\n按标注当时的识别结果计算，混合来源按实际条数计。"
}
fun Data.label(n:Notice,important:Boolean,keyword:String):Data {
    val sample=Label(n.id,important,n.info.important,n.info.engine)
    val trimmed=keyword.trim().take(60)
    val mem=if(trimmed.isBlank()) memories else listOf(Memory(word=trimmed,prefer=important,note="消息反馈"))+memories.filterNot { it.word==trimmed }
    return copy(labels=listOf(sample)+labels.filterNot { it.id==n.id },memories=mem)
}
