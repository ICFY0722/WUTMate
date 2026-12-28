package cn.wutmate.domain

import kotlinx.serialization.Serializable

/** Interoperability with the dedicated Android calendar. Never scan personal/default calendars. */
const val IWUT_PACKAGE="dev.tokenteam.iwut"
const val IWUT_ACCOUNT="iwut.tokenteam.dev"
const val IWUT_CALENDAR="iwut_schedule"
const val IWUT_SPAN=183L
const val IWUT_LIMIT=1200
private const val IWUT_NOTE="来自掌上吾理专用日历"

@Serializable data class IwutState(
    val grant:String="",val lastAttempt:Long=0,val lastOk:Long=0,val failure:String="",
    val from:Long=0,val entries:List<Course> = emptyList(),val skipped:Int=0
) {
    val enabled get()=grant.isNotEmpty()
    val fresh get()=enabled && lastOk>0 && lastAttempt==lastOk && failure.isEmpty()
    fun due(at:Long)=enabled && (lastAttempt<=0 || lastAttempt>at || at-lastAttempt>=30*MINUTE)
    fun status():String=when {
        failure.isNotEmpty()->failure
        !enabled->"读取掌上吾理写入手机的专用课表日历"
        lastOk==0L->"等待系统日历"
        else->"${entries.size} 个课次 · ${timestamp(lastOk)}"
    }
}

fun revokedCalendar()=IwutState(failure="日历授权已关闭，未保存的预览已清除")

private fun Course.fromIwut():Course {
    val fingerprint=stableHash(listOf(name,teacher,place,onDay,start,end).joinToString("\u0000"))
    return copy(id="iwut_$fingerprint",memo=IWUT_NOTE)
}

fun iwutTeacher(notes:String):String {
    val first=notes.lineSequence().firstOrNull().orEmpty().trim()
    if(!first.startsWith("教师:") && !first.startsWith("教师：") && !first.startsWith("Teacher:"))return ""
    return visibleText(first.dropWhile{it!=':' && it!='：'}.drop(1)).trim().take(100)
}

fun iwutCourse(title:String,room:String,notes:String,start:Long,end:Long,from:Long):Course? {
    if(start<=0 || end<=start || end-start>DAY || start%MINUTE!=0L || end%MINUTE!=0L)return null
    val day=today(start)
    if(day !in from until (from+IWUT_SPAN) || today(end)!=day || day !in 1..48000)return null
    val subject=visibleText(title).trim()
    val place=visibleText(room).trim().removePrefix("武理-")
    if(subject.length !in 1..200 || place.length>200 || subject.contains('\n') || place.contains('\n'))return null
    return Course(name=subject,place=place,teacher=iwutTeacher(notes),onDay=day,start=minute(start),end=minute(end)).fromIwut()
}

data class IwutDiff(val add:List<Course>,val collisions:Set<String>,val missing:List<Course>,val present:Int) {
    val best get()=add.map{it.id}.toSet()-collisions
    val size get()=add.size+missing.size
}

/** Treat an upstream disappearance only as a proposal. No source grants authority to write a timetable. */
fun Data.iwutChanges():IwutDiff {
    val read=iwut
    if(!read.fresh)return IwutDiff(emptyList(),emptySet(),emptyList(),0)
    val byDay=read.entries.groupBy{it.onDay}
    val present=courses.mapTo(hashSetOf()){it.id}
    val additions=mutableListOf<Course>()
    val conflicts=mutableSetOf<String>()
    var matched=0
    for((day,items) in byDay){
        val existing=classes(day)
        for(c in items) {
            if(c.id in present || existing.any{it.name==c.name && it.exam==c.exam && it.start==c.start && it.end==c.end &&
                    (it.place.isBlank() || c.place.isBlank() || it.place==c.place) &&
                    (it.teacher.isBlank() || c.teacher.isBlank() || it.teacher==c.teacher)}){matched++;continue}
            additions+=c
            if((existing+items).any{it.id!=c.id && it.start<c.end && it.end>c.start})conflicts+=c.id
        }
    }
    val active=read.entries.mapTo(hashSetOf()){it.id}
    val gone=if(read.entries.isEmpty() || read.skipped>0)emptyList() else courses.filter { c->
        c.id.startsWith("iwut_") && c.onDay in read.from until (read.from+IWUT_SPAN) && c.id !in active &&
            c==Course(name=c.name,place=c.place,teacher=c.teacher,onDay=c.onDay,start=c.start,end=c.end).fromIwut()
    }.sortedWith(compareBy({it.onDay},{it.start}))
    return IwutDiff(additions,conflicts,gone,matched)
}

fun Data.acceptIwut(preview:Data,add:Set<String>,remove:Set<String>):Data {
    require(iwut.fresh && iwut==preview.iwut && term==preview.term && courses==preview.courses){
        "课表或读取结果已更新，请重新核对"
    }
    val choices=iwutChanges()
    val before=choices.missing.filter{it.id in remove}
    val after=choices.add.filter{it.id in add}
    require(before.size==remove.size && after.size==add.size && before.size+after.size>0){"请先核对要变更的课次"}
    require(courses.size-before.size+after.size<=4000){"课程较多，请先整理以往学期"}
    return revise("掌上吾理 · 加入 ${after.size} 次，移除 ${before.size} 次",before,after)
}

private val iwutAcademicTitles=setOf("课表变动","新增上课安排","上课安排移除","新的考试安排","考试安排变动",
    "Timetable change","New class session","Class session removed","New exam scheduled","Exam arrangement updated")
private val iwutGradeTitles=setOf("有新成绩","New grade available")
fun iwutAcademicEvent(channel:String,title:String):Boolean =
    channel in setOf("course_reminder","exam_reminder") || title in iwutAcademicTitles || title in iwutGradeTitles

/** Flags, channel and package are checked before calling this function. Never retain grade details. */
fun iwutSummary(channel:String,title:String,body:()->String):String? {
    if(!iwutAcademicEvent(channel,title))return null
    if(title in iwutGradeTitles)return "掌上吾理有新成绩，请在原应用查看"
    val text=body().trim()
    if(text.isEmpty() || text.length>2000 || title.length>200)return null
    return listOf(title,text).filter{it.isNotBlank()}.distinct().joinToString("\n")
}
