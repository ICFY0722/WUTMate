package cn.wutmate.domain

const val WEB_QUOTE="网页摘录"
fun Incoming.marker()=stableHash(tag.ifBlank{link}+"|"+content+"|"+at)
fun Incoming.rawText()=if(detail.isBlank())content else "$content\n$WEB_QUOTE\n$detail"
fun Origin.quotedWeb()=dateOnly && excerpt && link.isNotBlank() && body.contains("\n$WEB_QUOTE\n")

fun Data.subscribe(pages:List<CampusPage>,enable:Boolean,details:Boolean=true):Data {
    val ids=pages.mapTo(hashSetOf()){it.feed().id}
    val rows=pages.map {p->
        val old=p.at(this)
        val changed=enable && (!old.enabled || old.detailed!=details)
        old.copy(enabled=enable,detailed=if(enable)details else old.detailed,
            subscriptionId=when{!enable->"";changed->newId();else->old.subscriptionId},
            lastCampusRoute=if(changed || !enable)0L else old.lastCampusRoute,
            lastAttempt=if(changed)0 else old.lastAttempt,failure=if(changed)"" else old.failure,
            incomplete=if(changed)false else old.incomplete)
    }
    return copy(feeds=rows+feeds.filterNot{it.id in ids})
}
fun Data.webFeeds()=campusPages.map{it.at(this)}.filter{it.enabled}
fun Feed.readyAt(at:Long,hours:Int,networkChanged:Boolean=false):Boolean {
    if(!enabled || type !in setOf("mail","web"))return false
    if(lastAttempt<=0 || lastAttempt>at)return true
    val minutes=when {
        type=="web" && networkChanged && failure.isNotEmpty()->2L
        type=="web" && (failure.isNotEmpty() || incomplete)->30L
        else->hours.coerceIn(1,48)*60L-10
    }
    return at-lastAttempt>=minutes*MINUTE
}

// Queue the check even inside the two-minute quiet period. Never drop a short
// cellular-to-campus transition, or force a refresh of unrelated public feeds.
internal fun Feed.alreadyCheckedRoute(handle:Long)=handle!=0L && lastCampusRoute==handle && lastAttempt>0
internal fun Feed.arrivalDelay(at:Long,changedRoute:Boolean):Long? {
    if(!enabled || id!=intranetPage.feed().id || type!="web")return null
    if(!changedRoute && failure.isEmpty() && !incomplete && missingQuotes.isEmpty())return null
    val elapsed=if(lastAttempt in 1..at)at-lastAttempt else 2*MINUTE
    return maxOf(8_000L,2*MINUTE-elapsed)
}

/** Only requests from active sources with a matching local receipt may be retried. */
internal fun Data.pendingQuotes(page:CampusPage,at:Long):List<String> {
    if(!page.at(this).let{it.enabled && it.detailed})return emptyList()
    val allowed=webFeeds().filter { it.detailed && (page.localOnly || it.id==page.feed().id) }
        .associate { it.title to it.seen.toHashSet() }
    return messages.asSequence().filterNot{it.archived}.flatMap{it.origins.asSequence()}
        .filter{it.dateOnly && it.excerpt && !it.quotedWeb() && it.name in allowed &&
            it.body.isNotBlank() && it.link.isNotBlank() && today(at)-today(it.at) in 0..7 &&
            page.article(it.link)==it.link && Incoming(it.body,it.name,it.at,it.link).marker() in allowed.getValue(it.name)}
        .sortedByDescending{it.at}.map{it.link}.distinct().take(240).toList()
}

private fun Data.recoverQuotes(page:CampusPage,recovered:Map<String,String>,at:Long):Pair<Data,Int> {
    if(recovered.isEmpty())return this to 0
    val expected=pendingQuotes(page,at).toHashSet()
    val permitted=recovered.filter{(url,text)->url in expected && text.isNotBlank() && text.length<=3201}
    if(permitted.isEmpty())return this to 0
    val enabled=webFeeds().filter{it.detailed}.mapTo(hashSetOf()){it.title}
    var count=0
    val result=messages.map {n->
        if(n.archived || n.origins.none{it.link in permitted})return@map n
        val origins=n.origins.map {o->
            val detail=permitted[o.link]
            if(detail==null || o.name !in enabled || !o.dateOnly || !o.excerpt || o.quotedWeb() ||
                o.body.length !in 1..400 || today(at)-today(o.at) !in 0..7)o
            else o.copy(body=o.body+"\n$WEB_QUOTE\n"+detail)
        }
        if(origins==n.origins)return@map n
        count++
        // A reviewed message, model result, saved task or schedule change must never be
        // rewritten by a later network response. Only complete its evidence section.
        val first=origins.first()
        if(n.reviewPending && n.info.engine=="本机规则" && n.text==n.origins.first().body && first!=n.origins.first()){
            val facts=analyze(first.body,first.at,first.name)
            n.copy(origins=origins,text=first.body,key=noticeKey(first.body,first.at),
                info=facts.copy(review=true,reason=facts.reason+"；网页摘录，请核对原文和附件"),analysisPending=false)
        } else n.copy(origins=origins)
    }
    return copy(messages=result) to count
}

fun Data.applySync(feed:Feed,batch:CampusBatch,at:Long):Data =
    applySync(feed,batch.items,at,batch.partial,batch.recovered,batch.missed,batch.remaining)

fun Data.applySync(feed:Feed,incoming:List<Incoming>,at:Long,partial:String="",
    recovered:Map<String,String> = emptyMap(),missed:List<String> = emptyList(),remaining:Boolean=false):Data {
    val items=incoming.filter{it.at in 1..at && it.content.isNotBlank()}.sortedByDescending{it.at}.distinctBy{it.marker()}
    val seenBefore=feed.seen.toHashSet()
    val unseen=items.filterNot{it.marker() in seenBefore}
    val wide=feed.type=="web" && feed.detailed
    val fresh=unseen.take(if(wide)240 else if(feed.lastOk==0L)3 else 20)
    val page=if(wide)campusPages.firstOrNull{it.feed().id==feed.id} else null
    val (filled,count)=if(page!=null)recoverQuotes(page,recovered,at) else this to 0
    var updated=filled
    var archived=0
    for(entry in fresh.asReversed()){
        val old=today(at)-today(entry.at)>7
        if(old)archived++
        updated=updated.ingest(entry.rawText(),entry.source,entry.at,entry.link,at,manual=false,
            excerpt=true,dateOnly=entry.dateOnly,historical=old)
    }
    val last=items.firstOrNull()?.let{" · 最近 "+date(today(it.at))}.orEmpty()
    val detail=buildString {
        append("已核对 ${items.size} 条，处理 ${fresh.size} 条")
        if(wide && fresh.isNotEmpty())append("，含 ${fresh.count{it.detail.isNotBlank()}} 条摘录")
        if(count>0)append("，补收 $count 条正文")
        if(archived>0)append("，历史归档 $archived 条")
        append(last)
        if(partial.isNotBlank())append("\n$partial")
    }
    val seen=if(!wide && feed.lastOk==0L)items else fresh
    return updated.feed(feed.copy(lastOk=at,lastAttempt=at,failure="",report=detail,missingQuotes=if(wide)missed else emptyList(),incomplete=remaining || partial.anyOf("部分后续页面","部分校内栏目"),
        seen=(seen.map{it.marker()}+feed.seen).distinct().take(if(wide)480 else 320)))
}
