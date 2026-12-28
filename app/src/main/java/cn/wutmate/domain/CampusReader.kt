package cn.wutmate.domain

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.IOException

data class CampusBatch(
    val items:List<Incoming>,val partial:String="",
    val recovered:Map<String,String> = emptyMap(),val missed:List<String> = emptyList(),val remaining:Boolean=false
)

/** Both the live reader and the replay tests go through the same URL and paging checks. */
class CampusReader(private val page:CampusPage,private val load:suspend (String)->String) {
    private suspend fun get(target:String):String {
        currentCoroutineContext().ensureActive()
        require(page.mayRead(target)){"栏目地址无法核实"}
        return load(target)
    }
    private suspend fun <T> optional(block:suspend ()->T):T?=try {
        block()
    }catch(cancel:CancellationException){throw cancel}
    catch(_:IOException){null}
    catch(_:IllegalArgumentException){null}

    suspend fun read(previous:Feed,at:Long=now(),pending:List<String> = emptyList()):CampusBatch {
        require(previous.id==page.feed().id)
        val first=page.listing(get(page.url),at)
        val known=previous.seen.toHashSet()
        val rows=first.items.toMutableList()
        val warnings=mutableListOf<String>()
        if(page.localOnly) {
            for(link in first.more) {
                val other=optional{page.listing(get(link),at,link)}
                if(other==null)warnings+="部分校内栏目暂不可用" else rows.addAll(other.items)
            }
            require(rows.isNotEmpty()){"校内栏目未返回可核实的条目"}
        }else if(previous.detailed){
            // Follow only verified, adjacent list pages. An old pinned story doesn't prove
            // that all newer entries on page two have been seen.
            var current=first
            val cutoff=if(previous.lastOk>0)today(previous.lastOk)-1 else today(at)-7
            for(index in 1..2) {
                val link=current.more.singleOrNull()?:break
                if(!previous.incomplete && current.items.all{it.marker() in known || today(it.at)<cutoff})break
                val next=optional{page.listing(get(link),at,link)}
                if(next==null){warnings+="部分后续页面未读取";break}
                rows+=next.items
                current=next
            }
        }
        val distinct=rows.distinctBy{it.link}.sortedByDescending{it.at}.take(240)
        if(!previous.detailed)return CampusBatch(distinct)

        // Keep the same network budget when filling in earlier titles. A public feed must
        // never fetch i.whut.edu.cn. Only the separately authorized intranet reader may do so.
        val prior=pending.filterTo(linkedSetOf()){page.article(it)==it}
        val fresh=distinct.filter {it.marker() !in known && today(at)-today(it.at) in 0..7 && page.article(it.link)==it.link}
        val targets=(fresh.map{it.link}+prior).distinct()
        val recentFailures=previous.missingQuotes.toSet()
        val (retry,other)=targets.partition{stableHash(it) in recentFailures}
        val again=retry.associateBy(::stableHash)
        val quotes=linkedMapOf<String,String>()
        val missed=mutableListOf<String>()
        for(link in (other+previous.missingQuotes.mapNotNull(again::get)).take(6)){
            val text=optional{page.extractArticle(link,get(link))}
            if(text.isNullOrBlank())missed+=stableHash(link) else quotes[link]=text
        }
        val expanded=distinct.map {entry->quotes[entry.link]?.let{entry.copy(detail=it)}?:entry}
        val later=other.size>6
        if(missed.isNotEmpty())warnings+="${missed.size} 条正文不可用，保留标题"
        if(later)warnings+="其余近期正文将在后续同步时尝试补收"
        val portals=if(page.localOnly)0 else distinct.count{campusPortalArticle(it.link)}
        if(portals>0)warnings+="$portals 条原文在综合信息网"
        val deferred=previous.missingQuotes.filter{it in again && it !in missed && again[it] !in quotes}
        return CampusBatch(expanded,warnings.distinct().joinToString("。"),quotes.filterKeys{it in prior},
            (deferred+missed).takeLast(48),later)
    }
}
