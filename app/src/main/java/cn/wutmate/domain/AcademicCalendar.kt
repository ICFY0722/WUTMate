package cn.wutmate.domain

import kotlinx.serialization.Serializable

// Kept only with the encrypted account cache. The source id describes a version
// of a meeting, whereas the local id must survive changes for reminders and tasks.
@Serializable data class OfficeLink(val source:String,val saved:Course,val code:String="",val removed:Boolean=false)
internal class CalendarMerge(val state:AcademicSnapshot,val data:Data,val message:String)
private class Proposal(val remote:Course,val previous:OfficeLink?,val code:String,id:String=previous?.saved?.id?:remote.id){
    val local=remote.copy(id=id)
    val link=OfficeLink(remote.id,local,code)
}
private fun Course.equivalent(other:Course)=exam==other.exam && name==other.name &&
    start==other.start && end==other.end && (place==other.place || place.isBlank() || other.place.isBlank())

// Revisions are newest first. A lost row alone is not evidence of an intentional removal.
private fun Data.removedOfficeIds():Set<String>{
    val seen=hashSetOf<String>()
    val removed=hashSetOf<String>()
    for(r in revisions){
        val kept=if(r.undone)r.before else r.after
        val gone=if(r.undone)r.after else r.before
        for(c in kept)seen.add(c.id)
        for(c in gone)if(seen.add(c.id))removed+=c.id
    }
    return removed
}

// A cached gap can advance the next online check. Never use the cache to write a row.
internal fun AcademicSnapshot.needsCalendarRepair(d:Data):Boolean{
    if(!canWriteCalendar())return false
    val local=d.courses.mapTo(hashSetOf()){it.id}
    val removed=d.removedOfficeIds()
    val sources=links.associateBy{it.source}
    val excluded=protectedSources.toHashSet()
    val byDay=mutableMapOf<Long,List<Course>>()
    fun absent(c:Course):Boolean{
        val link=sources[c.id]
        val key=link?.saved?.id?:c.id
        if(key in local || link?.removed==true || key in removed || c.id in excluded)return false
        return byDay.getOrPut(c.onDay){d.classes(c.onDay)}.none{c.equivalent(it)}
    }
    return lessonTime==attempt && lessons.any(::absent) || examTime==attempt && exams.any(::absent)
}

// Keep the normal poll even after the short retry window. A route change may wake
// pending rows sooner. Never retry a user removal, a paused account or a challenge.
internal const val MAX_CALENDAR_RETRIES=3
internal fun AcademicSnapshot.hasCalendarBacklog()=waitingForNetwork || partialLessons ||
    calendarWriteFailed || unscheduled.isNotEmpty() || retryRows.isNotEmpty() ||
    lastCalendarCheck>0 && (lessonTime!=lastCalendarCheck || examTime!=lastCalendarCheck)

internal fun AcademicSnapshot.retryAllowed()=periodicAllowed() && hasCalendarBacklog() &&
    (waitingForNetwork || retryRound<MAX_CALENDAR_RETRIES)

// A new campus route warrants a fresh read even if the last sync succeeded.
// Coalesce Wi-Fi flapping and concurrent work behind the same five-minute floor.
internal fun AcademicSnapshot.arrivalCooldown(at:Long):Long{
    val elapsed=at-lastCalendarCheck
    return if(lastCalendarCheck<=0L || elapsed<0)0L else (5*MINUTE-elapsed).coerceAtLeast(0L)
}
internal fun AcademicSnapshot.arrivalDelayMs(at:Long)=arrivalCooldown(at)+8000L

internal fun AcademicSnapshot.nextCheckDelay(at:Long,arrival:Boolean=false,localGap:Boolean=false):Long{
    val elapsed=at-lastCalendarCheck
    if(lastCalendarCheck==0L || elapsed<0)return 0L
    val incomplete=hasCalendarBacklog()
    val interval=when{
        localGap || waitingForNetwork || incomplete && arrival->5*MINUTE
        incomplete->30*MINUTE
        else->3*60*MINUTE
    }
    return (interval-elapsed).coerceAtLeast(0L)
}

internal fun AcademicSnapshot.canWriteCalendar(explicit:Boolean=false)=linked && !expired && (auto || explicit) &&
    attempt>0 && (lessonTime==attempt || examTime==attempt)

internal fun AcademicSnapshot.mergeCalendar(old:AcademicSnapshot,d:Data,explicit:Boolean=false):CalendarMerge{
    if(!canWriteCalendar(explicit))return CalendarMerge(this,d,"")
    require(!old.linked || old.owner==owner){"学校账号已变化"}
    val current=d.courses.associateBy{it.id}
    val sameTerm=old.owner==owner && old.term==term
    val links=if(sameTerm)old.links.associateByTo(linkedMapOf()){it.saved.id} else linkedMapOf()
    // Adopt only exact official imports, never a user event with the same title.
    // Revision evidence distinguishes a removed/undone import from an unseen row.
    if(sameTerm){
        val past=d.revisions.asSequence().flatMap{it.after.asSequence()}.filter{it.id.startsWith("jw_")}.map{it.id}.toHashSet()
        for(c in old.lessons+old.exams){
            if(c.id.startsWith("jw_") && (current[c.id]==c || c.id in past) && c.id !in links &&
                links.values.none{it.source==c.id})links[c.id]=OfficeLink(c.id,c,old.codes[c.id].orEmpty())
        }
    }
    val removed=d.removedOfficeIds()
    // Retain deliberate removals in the encrypted mapping beyond the 200-revision window.
    for((id,link) in links.toMap()){
        if(id in removed && id !in current)links[id]=link.copy(removed=true)
        else if(link.removed && current[id]==link.saved)links[id]=link.copy(removed=false)
    }
    val known=if(sameTerm)(old.lessons+old.exams).mapTo(hashSetOf()){it.id} else emptySet()
    val retries=linkedSetOf<String>()
    val priorRetries=if(sameTerm)old.retryRows.toHashSet() else emptySet()
    val failedLessons=if(sameTerm)old.skippedLessons.mapTo(hashSetOf()){it.substringBefore(" · ")} else emptySet()
    val waitingExams=if(sameTerm)old.unscheduled.mapTo(hashSetOf()){it.substringBefore(" · ")} else emptySet()
    val repairs=mutableSetOf<String>()
    val reasons=mutableMapOf<String,String>()
    fun explain(c:Course,reason:String){reasons[c.id]=reason}
    val proposals=mutableListOf<Proposal>()
    val unresolved=linkedSetOf<String>()
    var held=0
    val ignored=mutableSetOf<String>()
    val missing=mutableSetOf<String>()
    val localDays=mutableMapOf<Long,List<Course>>()
    fun present(c:Course)=localDays.getOrPut(c.onDay){d.classes(c.onDay)}.any{c.equivalent(it)}
    fun restore(c:Course,p:OfficeLink){
        val id=p.saved.id
        if(!explicit && (p.removed || id in removed)){
            explain(c,"本机已删除或撤销，保留你的选择")
            ignored+=c.id
            return
        }
        if(present(c))return
        proposals+=Proposal(c,null,codes[c.id].orEmpty().ifBlank{p.code},id)
        repairs+=c.id
    }
    fun module(exam:Boolean,rows:List<Course>,fresh:Boolean){
        if(!fresh)return
        val previous=links.values.filter{it.saved.exam==exam}
        val oldBySource=previous.associateBy{it.source}
        val incoming=rows.associateBy{it.id}
        val left=previous.filterNot{it.source in incoming}.toMutableList()
        val right=mutableListOf<Course>()
        for(c in incoming.values){
            val prev=oldBySource[c.id]
            if(prev!=null){
                if(current[prev.saved.id]!=prev.saved){
                    if(current[prev.saved.id]==null)restore(c,prev)
                    else{
                        ignored+=c.id
                        explain(c,"本机已手动修改，未覆盖")
                    }
                }
            }else if(current[c.id]==c && c.id.startsWith("jw_") && c.id !in links){
                links[c.id]=OfficeLink(c.id,c,codes[c.id].orEmpty())
            }else right+=c
        }

        pairChanges(left,right){p,r->
            val code=codes[r.id].orEmpty().ifBlank{p.code}
            when {
                current[p.saved.id]==null && (exam || !partialLessons)->restore(r,p)
                current[p.saved.id]==p.saved && (exam || !partialLessons)->proposals+=Proposal(r,p,code)
                current[p.saved.id]==r.copy(id=p.saved.id)->links[p.saved.id]=OfficeLink(r.id,current.getValue(p.saved.id),code)
                else->{
                    ignored+=r.id
                    unresolved+=p.saved.id
                    if(!exam && partialLessons && current[p.saved.id]==p.saved)retries+=r.id
                    explain(r,if(!exam && partialLessons)"课表返回不完整，暂不调整原课次"
                        else "本机已手动修改，未覆盖")
                }
            }
        }
        for(c in right){
            if(left.any{sameSubject(it,c)} || c.id in current || c.id in links){
                held++
                ignored+=c.id
                retries+=c.id
                explain(c,"有多条可能对应的日程，无法确认要更新哪一条")
            }else if(!explicit && c.id in removed){
                explain(c,"本机已删除或撤销，保留你的选择")
                links[c.id]=OfficeLink(c.id,c,codes[c.id].orEmpty(),removed=true)
                ignored+=c.id
            }else if(!present(c)){
                proposals+=Proposal(c,null,codes[c.id].orEmpty())
                if(c.id in known)repairs+=c.id
            }
        }
        // A missing row is never authority to delete a local event.
        if(exam || !partialLessons)left.filter{current[it.saved.id]==it.saved}.forEach{missing+=it.saved.id}
    }
    module(false,lessons,lessonTime==attempt)
    module(true,exams,examTime==attempt)

    // Both school events matter even if their times overlap. Keep manual edits protected.
    val safe=proposals.filter{p->
        val c=p.local
        // A distinct new school meeting can coexist with a personal event. Never
        // overwrite a manual change, or move an existing row into a personal conflict.
        val blocked=d.conflicts(c).any{event->
            val other=event.course
            links[other.id]?.saved!=other && (p.previous!=null || other.exam==c.exam && other.name==c.name)
        }
        if(blocked){
            held++
            retries+=p.remote.id
            explain(p.remote,if(p.previous==null)"同名日程时间重叠，请核对本机安排" else "调整后的时间与个人日程冲突，保留原安排")
            p.previous?.let{unresolved+=it.saved.id;ignored+=p.remote.id}
        }
        !blocked
    }
    val before=safe.mapNotNull{it.previous?.saved}
    val after=safe.map{it.local}
    require(d.courses.size+after.size-before.size<=4000){"课表记录过多，请先整理旧课次"}
    // A first successful module read after an outage can have no comparison
    // baseline. Mark only meetings actually written, never a successful empty read.
    if(sameTerm)for(p in safe){
        val c=p.remote
        val previousRead=if(c.exam)old.examTime else old.lessonTime
        val failedRead=old.lastCalendarCheck>0 && previousRead!=old.lastCalendarCheck ||
            (if(c.exam)"查询考试" else "查询课表") in old.importIssueKeys || "教务" in old.importIssueKeys
        if(c.id in priorRetries || old.calendarWriteFailed && c.id in known ||
            p.previous==null && (failedRead || c.name in (if(c.exam)waitingExams else failedLessons)))
            repairs+=c.id
    }
    val restored=safe.filter{it.remote.id in repairs}
    val added=safe.filter{it.previous==null && it.remote.id !in repairs}
    val label=buildList{
        if(restored.isNotEmpty())add("自动补齐 ${restored.count{!it.local.exam}} 个课次、${restored.count{it.local.exam}} 场考试")
        if(added.isNotEmpty())add("新增 ${added.count{!it.local.exam}} 个课次、${added.count{it.local.exam}} 场考试")
        val updates=safe.count{it.previous!=null && it.remote.id !in repairs}
        if(updates>0)add("更新 $updates 项")
    }.joinToString("，")
    val updated=if(safe.isEmpty())d else d.revise("本科教务 · $label",before,after)
    for(p in safe)links[p.local.id]=p.link
    val clashes=after.count{updated.conflicts(it).isNotEmpty()}
    // Recount actual occurrences after merging, including matching hand-entered or
    // recurring rows. Do not treat a link by itself as proof of a local event.
    val written=updated.courses.associateBy{it.id}
    val bySource=links.values.associateBy{it.source}
    val finalDays=mutableMapOf<Long,List<Course>>()
    fun accounted(c:Course):Boolean{
        val link=bySource[c.id]
        if(link!=null && written[link.saved.id]==c.copy(id=link.saved.id))return true
        return finalDays.getOrPut(c.onDay){updated.classes(c.onDay)}.any{c.equivalent(it)}
    }
    val blocked=mutableMapOf<String,List<String>>()
    fun auditModule(key:String,label:String,rows:List<Course>):String{
        val absent=rows.filterNot(::accounted)
        blocked[key]=absent.map{c->
            val reason=reasons[c.id]?:"本机未找到匹配日程，请核对"
            "未导入"+c.importDescription()+"\n"+reason
        }
        return "$label ${rows.size-absent.size}/${rows.size}"
    }
    val audit=buildList{
        if(lessonTime==attempt)add(auditModule("课表","课次",lessons)+if(partialLessons)"（部分数据）" else "")
        if(examTime==attempt)add(auditModule("考试","考试",exams))
    }.joinToString(" · ")
    val summary=buildList{
        add(if(safe.isEmpty())"本次没有新增或变更" else label)
        if(clashes>0)add("$clashes 项时间重叠，已保留教务安排")
        if(held>0)add("$held 项冲突或无法匹配")
        if(ignored.size>held || unresolved.isNotEmpty())add("部分日程已保留本机安排")
        if(missing.isNotEmpty())add("${missing.size} 项校方未再返回，原日程已保留")
        if(examTime==attempt && unscheduled.isNotEmpty())add("${unscheduled.size} 项考试时间待核对")
    }.joinToString("，")
    val receipt="本机匹配教务  $audit\n$summary"
    val keepReviews=if(!sameTerm)emptyList() else old.reviewLocal.filter{key->
        val c=current[key]?:return@filter false
        (if(c.exam)examTime else lessonTime)!=attempt
    }
    if(sameTerm){
        val stale=buildSet{
            if(lessonTime!=attempt)addAll(old.lessons.map{it.id})
            if(examTime!=attempt)addAll(old.exams.map{it.id})
        }
        ignored+=old.protectedSources.filter{it in stale}
        retries+=priorRetries.filter{it in stale}
    }
    val snapshot=copy(links=links.values.toList(),calendarAt=attempt,calendarSummary=receipt,calendarWriteFailed=false,
        retryRows=retries.toList(),waitingForNetwork=false,
        repairedRows=restored.sortedByDescending{it.remote.exam}.map{"已补齐"+it.remote.importDescription()},blockedRows=blocked,
        reviewLocal=(keepReviews+missing+unresolved).distinct(),protectedSources=ignored.toList())
    return CalendarMerge(snapshot,updated,receipt)
}

internal fun AcademicSnapshot.sameSubject(a:OfficeLink,b:Course):Boolean{
    val code=codes[b.id].orEmpty()
    return if(a.code.isNotBlank() && code.isNotBlank())a.code==code else a.saved.name==b.name
}

// Caller has eliminated exact versions. Consume only unambiguous pairs,
// independently of the order of records returned by the school.
internal fun AcademicSnapshot.pairChanges(left:MutableList<OfficeLink>,right:MutableList<Course>,accept:(OfficeLink,Course)->Unit){
    fun pair(scope:(Course,Course)->Boolean){
        val pairs=right.mapNotNull{r->
            val p=left.singleOrNull{sameSubject(it,r) && scope(it.saved,r)}?:return@mapNotNull null
            if(right.count{sameSubject(p,it) && scope(p.saved,it)}!=1)return@mapNotNull null
            p to r
        }
        for((p,r) in pairs){
            left.remove(p)
            right.remove(r)
            accept(p,r)
        }
    }
    pair{a,b->a.onDay==b.onDay && a.start==b.start}
    pair{a,b->a.onDay==b.onDay}
    pair{a,b->monday(a.onDay)==monday(b.onDay)}
    pair{_,_->true}
}
