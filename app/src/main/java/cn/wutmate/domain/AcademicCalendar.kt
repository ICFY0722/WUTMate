package cn.wutmate.domain

import kotlinx.serialization.Serializable

// Kept only with the encrypted account cache. The source id describes a version
// of a meeting, whereas the local id must survive changes for reminders and tasks.
@Serializable data class OfficeLink(val source:String,val saved:Course,val code:String="")
internal class CalendarMerge(val state:AcademicSnapshot,val data:Data,val message:String)
private class Proposal(val remote:Course,val previous:OfficeLink?,val code:String,id:String=previous?.saved?.id?:remote.id){
    val local=remote.copy(id=id)
    val link=OfficeLink(remote.id,local,code)
}
private fun Course.equivalent(other:Course)=exam==other.exam && name==other.name &&
    start==other.start && end==other.end && (place==other.place || place.isBlank() || other.place.isBlank())

internal fun AcademicSnapshot.nextCheckDelay(at:Long,arrival:Boolean=false):Long{
    val elapsed=at-lastCalendarCheck
    if(lastCalendarCheck==0L || elapsed<0)return 0L
    val incomplete=partialLessons || lessonTime!=lastCalendarCheck || examTime!=lastCalendarCheck
    val interval=when{
        incomplete && arrival->5*MINUTE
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
    val proposals=mutableListOf<Proposal>()
    val unresolved=linkedSetOf<String>()
    var held=0
    val ignored=mutableSetOf<String>()
    val missing=mutableSetOf<String>()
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
                    if(explicit && current[prev.saved.id]==null)proposals+=Proposal(c,null,codes[c.id].orEmpty(),prev.saved.id)
                    else ignored+=c.id
                }
            }else if(current[c.id]==c && c.id.startsWith("jw_") && c.id !in links){
                links[c.id]=OfficeLink(c.id,c,codes[c.id].orEmpty())
            }else right+=c
        }

        pairChanges(left,right){p,r->
            val code=codes[r.id].orEmpty().ifBlank{p.code}
            when {
                current[p.saved.id]==p.saved && (exam || !partialLessons)->proposals+=Proposal(r,p,code)
                current[p.saved.id]==r.copy(id=p.saved.id)->links[p.saved.id]=OfficeLink(r.id,current.getValue(p.saved.id),code)
                else->{ignored+=r.id;unresolved+=p.saved.id}
            }
        }
        for(c in right){
            if(left.any{sameSubject(it,c)} || c.id in current || c.id in links){
                held++
                ignored+=c.id
            }else if(d.classes(c.onDay).none{c.equivalent(it)}){
                proposals+=Proposal(c,null,codes[c.id].orEmpty())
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
        val blocked=d.conflicts(c).any{links[it.course.id]?.saved!=it.course}
        if(blocked){held++;p.previous?.let{unresolved+=it.saved.id;ignored+=p.remote.id}}
        !blocked
    }
    val before=safe.mapNotNull{it.previous?.saved}
    val after=safe.map{it.local}
    require(d.courses.size+after.size-before.size<=4000){"课表记录过多，请先整理旧课次"}
    val count=safe.count{it.previous==null && !it.local.exam}
    val examsAdded=safe.count{it.previous==null && it.local.exam}
    val label="新增 $count 个课次、$examsAdded 场考试，更新 ${before.size} 项"
    val updated=if(safe.isEmpty())d else d.revise("本科教务 · $label",before,after)
    for(p in safe)links[p.local.id]=p.link
    val clashes=after.count{updated.conflicts(it).isNotEmpty()}
    val summary=buildList{
        add(if(safe.isEmpty())"本次没有新增或变更" else label)
        if(clashes>0)add("$clashes 项时间重叠，已保留教务安排")
        if(held>0)add("$held 项冲突或无法匹配")
        if(ignored.size>held || unresolved.isNotEmpty())add("部分日程已保留本机安排")
        if(missing.isNotEmpty())add("${missing.size} 项校方未再返回，原日程已保留")
        if(examTime==attempt && unscheduled.isNotEmpty())add("${unscheduled.size} 项考试时间待核对")
    }.joinToString("，")
    val keepReviews=if(!sameTerm)emptyList() else old.reviewLocal.filter{key->
        val c=current[key]?:return@filter false
        (if(c.exam)examTime else lessonTime)!=attempt
    }
    val snapshot=copy(links=links.values.toList(),calendarAt=attempt,calendarSummary=summary,
        reviewLocal=(keepReviews+missing+unresolved).distinct(),protectedSources=ignored.toList())
    return CalendarMerge(snapshot,updated,summary)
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
