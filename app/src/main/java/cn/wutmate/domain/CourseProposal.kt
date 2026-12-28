package cn.wutmate.domain

/** Only facts from the notice. Zero dates and null times stay unknown until the editor is opened. */
data class CourseProposal(
    val oldDay:Long=0, val newDay:Long=0, val start:Int?=null, val end:Int?=null,
    val place:String="", val campus:String=""
) {
    fun description(kind:String):String=buildList{
        if(kind=="调课" || kind=="停课")add(if(oldDay>0)"原定 ${date(oldDay)}" else "原日期待核对")
        if(kind!="停课"){
            add(if(newDay>0)"${if(kind=="调课")"改至"else "日期"} ${date(newDay)}"else "日期待核对")
            if(start!=null)add(clock(start)+if(end!=null)"–${clock(end)}"else " 开始，结束时间待核对")
            else add("起止时间待核对")
            if(place.isNotBlank())add(place)
            if(campus.isNotBlank() && campus !in place)add(campus)
        }
    }.joinToString(" · ")
    /** Preserve the existing duration only as an editable suggestion when the notice omits an end. */
    fun draft(c:Course):Course {
        val base=c.copy(id=newId(),weeks=emptyList(),cancelled=emptySet(),rule=c.rule?.copy(instants=emptyList()),
            place=place.ifEmpty{c.place},campus=campus.ifEmpty{c.campus})
        if(start==null || start>=1439)return base
        val until=end?:minOf(1439,start+(c.end-c.start))
        return base.copy(start=start,end=until,fromSlot=0,toSlot=0)
    }
}
private val movement=Regex("""(?:改为|改至|改到|调整为|调整至|调整到|调至|调到|推迟到|推迟至|提前到|提前至|挪到|变更为|顺延至|延期至|更正为|改在|移至)""")
private val classRange=Regex("""(?<!\d)(\d{1,2}:\d{2})\s*(?:-|—+|–|~|至|到)\s*(\d{1,2}:\d{2})(?!\d)""")
private val unclearTime=Regex("""暂定|待定|待通知|时间未定|可能|预计|另行通知|尚未确定|左右|二选一""")
private fun String.singleDate(at:Long):Long {
    val items=dateRx.findAll(this).toList()
    if(items.size!=1)return 0
    return readDay(items.single().value,at)?.takeIf{it in 1L..47845L}?:0
}
fun Notice.proposal():CourseProposal {
    val body=cleanText(text)
    if(risky(body) || origins.firstOrNull()?.excerpt==true || unclearTime.containsMatchIn(body))return CourseProposal()
    val stop=info.change=="停课"
    val move=info.change=="调课"
    val changes=movement.findAll(body).filter {
        val prior=body.substring(0,it.range.first).trimEnd()
        !prior.endsWith("地点")&&!prior.endsWith("教室")&&!prior.endsWith("校区")&&!prior.endsWith("考场")
    }.toList()
    if(changes.size>1)return CourseProposal()
    val mark=changes.singleOrNull()
    val after=if(mark==null)body else body.substring(mark.range.last+1)
    val before=if(mark==null)body else body.substring(0,mark.range.first)
    val original=when{
        stop->body.singleDate(at)
        move && (mark!=null || body.anyOf("换教室","教室改","地点改","地点调整"))->before.singleDate(at)
        else->0L
    }
    if(stop)return CourseProposal(oldDay=original)
    val day=after.singleDate(at)
    val range=classRange.findAll(after).singleOrNull()
    val parsed=if(day>0)parseMoment(after,at) else ParsedTime()
    val from=range?.let{parseClock(it.groupValues[1])}
    val to=range?.let{parseClock(it.groupValues[2])}
    val safeRange=day>0 && from!=null && to!=null && from<to &&
        !Regex("""(?:下午|晚上|傍晚|晚)\s*[0]?[1-9]:""").containsMatchIn(after)
    val start=when{
        safeRange->from
        day>0 && parsed.at>0 && today(parsed.at)==day->minute(parsed.at)
        else->null
    }
    return CourseProposal(oldDay=original,newDay=day,start=start,end=if(safeRange)to else null,
        place=locationOf(after),campus=info.campus.takeIf{it in after}.orEmpty())
}
