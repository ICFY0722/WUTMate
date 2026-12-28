package cn.wutmate.domain

import kotlinx.serialization.Serializable

// Encrypted with the account snapshot. Each line describes the school's
// previous and current versions, never the user's private notes or overrides.
@Serializable data class OfficeChanges(val at:Long,val term:String,val entries:List<String>,
    val repaired:List<String> = emptyList(),val problems:List<String> = emptyList()){
    val size get()=entries.size+repaired.size+problems.size
    val title get()=if(repaired.isEmpty() && problems.isEmpty())"课表和考试变动 · ${entries.size} 项"
        else buildList{
            if(repaired.isNotEmpty())add("已补齐 ${repaired.size} 项")
            if(problems.isNotEmpty())add("未导入 ${problems.size} 项")
            if(entries.isNotEmpty())add("变动 ${entries.size} 项")
        }.joinToString(" · ")
    fun preview():String{
        // Keep both types of repair and at least one reason visible in a mixed batch.
        val shown=if(repaired.isEmpty() && problems.isEmpty())entries.take(3)
        else listOfNotNull(repaired.firstOrNull{it.startsWith("已补齐考试")},
            repaired.firstOrNull{it.startsWith("已补齐课程")},problems.firstOrNull(),entries.firstOrNull())
            .plus(repaired).plus(problems).plus(entries).distinct().take(4)
        val more=size-shown.size
        return shown.joinToString("\n\n") + if(more>0)"\n还有 $more 项，点按查看全部" else ""
    }
}

internal fun String.displayField()=replace(Regex("""[\s\p{Cc}\p{Cf}]+""")," ").trim().take(100).ifBlank{"未公布"}
private fun Course.slot()="${date(onDay)} ${weekName(onDay)} ${clock(start)}–${clock(end)}"
private fun Course.seat()=memo.substringAfter("座位 ","")
private fun Course.kind()=if(exam)"考试" else "课程"
private fun Course.location()=if(exam)"考场" else "教室"
private fun Course.description()=buildList {
    add(slot())
    if(place.isNotBlank())add(location()+" "+place.displayField())
    if(exam && seat().isNotBlank())add("座位 "+seat().displayField())
    if(!exam && teacher.isNotBlank())add("教师 "+teacher.displayField())
}.joinToString(" · ")

internal fun Course.importDescription()=kind()+" · "+name.displayField()+"\n"+description()

private fun Course.delta(old:Course):String{
    val changedTime=onDay!=old.onDay || start!=old.start || end!=old.end
    val lines=buildList{
        fun field(label:String,before:String,after:String){
            if(before!=after)add("$label ${before.displayField()} → ${after.displayField()}")
        }
        add(kind()+" · "+name.displayField())
        if(changedTime)field("时间",old.slot(),slot()) else add(slot())
        field(location(),old.place,place)
        if(exam)field("座位",old.seat(),seat())
        field("教师",old.teacher,teacher)
        field("名称",old.name,name)
        if(!exam)field("节次",old.memo.removePrefix("本科教务 · "),memo.removePrefix("本科教务 · "))
    }
    return lines.joinToString("\n")
}

// Compare only successful snapshots of the same module. Using local revisions
// as the baseline would report user edits, undo, or delayed conflict resolution.
internal fun AcademicSnapshot.recordChanges(old:AcademicSnapshot,d:Data):AcademicSnapshot{
    if(!linked || expired || owner!=old.owner || term!=old.term || attempt<=0L)return this
    val entries=mutableListOf<String>()
    val local=d.courses.associateBy{it.id}
    val recovered=if(calendarAt==attempt && !calendarWriteFailed)repairedRows.toHashSet() else emptySet()
    val applied=links.filter{it.saved==local[it.saved.id]}.mapTo(hashSetOf()){it.source}
    fun status(c:Course)=if(c.id in applied || local[c.id]==c)"" else "\n待核对 · 未自动写入"
    fun diff(before:List<Course>,after:List<Course>,incomplete:Boolean=false){
        val was=before.associateBy{it.id}
        val current=after.associateBy{it.id}
        val left=was.values.filter{it.id !in current}.map{OfficeLink(it.id,it,old.codes[it.id].orEmpty())}.toMutableList()
        val right=current.values.filter{it.id !in was}.toMutableList()
        pairChanges(left,right){p,r->entries+=r.delta(p.saved)+status(r)}
        for(c in right){
            if(recovered.isNotEmpty() && "已补齐"+c.importDescription() in recovered)continue
            val action=when{
                left.any{sameSubject(it,c)}->"待核对"
                c.exam && c.name in old.unscheduled->"已排定"
                else->"新增"
            }
            entries+="$action${c.kind()} · ${c.name.displayField()}\n${c.description()}"+status(c)
        }
        if(!incomplete)for(p in left){
            val c=p.saved
            val reason=if(c.exam && c.name in unscheduled)"时间待定" else "本次未返回，请向学校核实"
            entries+="待核对${c.kind()} · ${c.name.displayField()}\n原安排 ${c.description()}\n$reason"
        }
    }
    if(examTime==attempt && old.examTime>0){
        diff(old.exams,exams)
        val known=old.unscheduled.toSet()+old.exams.map{it.name}
        for(name in unscheduled.distinct())if(name !in known)entries+="考试待核对 · ${name.displayField()}\n时间尚未确定"
    }
    if(lessonTime==attempt && old.lessonTime>0){
        diff(old.lessons,lessons,partialLessons)
    }
    if(entries.isEmpty())return this
    return withHistory(old,OfficeChanges(attempt,term,entries))
}

private fun AcademicSnapshot.withHistory(old:AcademicSnapshot,latest:OfficeChanges):AcademicSnapshot{
    val history=mutableListOf(latest)
    var budget=2000-latest.size
    for(batch in old.changes.take(11)){
        budget-=batch.size
        if(budget<0)break
        history+=batch
    }
    return copy(changes=history)
}

// Called after the transaction, before persisting the snapshot and posting one notification.
// Retain only fingerprints for deduplication. A failed query cannot clear the previous row issues.
internal fun AcademicSnapshot.recordImportResult(old:AcademicSnapshot,explicit:Boolean=false):AcademicSnapshot{
    if(!linked || expired || !auto && !explicit || attempt<=0 || old.linked && owner!=old.owner)return this
    val same=owner==old.owner && term==old.term
    val previous=if(same)old.importIssueKeys else emptyMap()
    val keys=previous.toMutableMap()
    val problems=mutableListOf<String>()
    var changed=false
    fun check(group:String,details:List<String>){
        val fingerprints=details.map(::stableHash).distinct().sorted()
        val prior=previous[group].orEmpty().toHashSet()
        if(fingerprints.any{it !in prior})changed=true
        if(fingerprints.isEmpty())keys.remove(group) else keys[group]=fingerprints
        problems+=details
    }
    val committed=calendarAt==attempt && !calendarWriteFailed
    val repaired=if(committed)repairedRows else emptyList()
    if(committed){
        for((key,rows) in blockedRows)check(key,rows)
        check("写入",emptyList())
    }
    if(lessonTime==attempt || "课表" in queryFailures && skippedLessons!=old.skippedLessons){
        check("课程格式",skippedLessons.map{"未导入课程 · "+it.substringBefore(" · ").displayField()+"\n"+
            it.substringAfter(" · ","上课信息不完整").displayField()})
    }
    if(examTime==attempt){
        check("待排",unscheduled.map{"未导入考试 · "+it.substringBefore(" · ").displayField()+"\n"+
            it.substringAfter(" · ","校方尚未安排考试时间").displayField()})
    }
    check("教务",queryFailures["教务"]?.let{listOf("课表和考试 · 未能更新\n"+it.displayField())}.orEmpty())
    for(label in listOf("课表","考试")){
        val reason=queryFailures[label]
        if(reason!=null)check("查询"+label,listOf("$label · 未能更新\n"+reason.displayField()))
        else if((if(label=="课表")lessonTime else examTime)==attempt)check("查询"+label,emptyList())
    }
    if(calendarWriteFailed && (lessonTime==attempt || examTime==attempt)){
        check("写入",listOf("本机日程未写入\n"+issue.substringAfterLast('\n').displayField()))
    }
    val clean=copy(importIssueKeys=keys,queryFailures=emptyMap(),repairedRows=emptyList(),blockedRows=emptyMap())
    if(!changed && repaired.isEmpty())return clean
    val batch=changes.firstOrNull()?.takeIf{it.at==attempt && it!=old.changes.firstOrNull()}
    val school=batch?.entries.orEmpty().filterNot{it.startsWith("考试待核对 · ") && it.endsWith("时间尚未确定")}
    return clean.withHistory(old,OfficeChanges(attempt,term,school,repaired,problems))
}
