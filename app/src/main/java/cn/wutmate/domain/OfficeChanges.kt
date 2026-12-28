package cn.wutmate.domain

import kotlinx.serialization.Serializable

// Encrypted with the account snapshot. Each line describes the school's
// previous and current versions, never the user's private notes or overrides.
@Serializable data class OfficeChanges(val at:Long,val term:String,val entries:List<String>){
    val title get()="课表和考试变动 · ${entries.size} 项"
    fun preview():String{
        val shown=entries.take(3)
        val more=entries.size-shown.size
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
    val applied=links.filter{it.saved==local[it.saved.id]}.mapTo(hashSetOf()){it.source}
    fun status(c:Course)=if(c.id in applied || local[c.id]==c)"" else "\n待核对 · 未自动写入"
    fun diff(before:List<Course>,after:List<Course>,incomplete:Boolean=false){
        val was=before.associateBy{it.id}
        val current=after.associateBy{it.id}
        val left=was.values.filter{it.id !in current}.map{OfficeLink(it.id,it,old.codes[it.id].orEmpty())}.toMutableList()
        val right=current.values.filter{it.id !in was}.toMutableList()
        pairChanges(left,right){p,r->entries+=r.delta(p.saved)+status(r)}
        for(c in right){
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
    val latest=OfficeChanges(attempt,term,entries)
    val history=mutableListOf(latest)
    var budget=2000-entries.size
    for(batch in old.changes.take(11)){
        budget-=batch.entries.size
        if(budget<0)break
        history+=batch
    }
    return copy(changes=history)
}
