package cn.wutmate.domain

import java.net.URI
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

internal const val OFFICE_HOST="jwxt.whut.edu.cn"
internal const val OFFICE_HOME="https://jwxt.whut.edu.cn/jwapp/sys/homeapp/index.do?forceCas=1"
internal const val OFFICE_LOGIN="https://zhlgd.whut.edu.cn/tpass/login?service=https%3A%2F%2Fjwxt.whut.edu.cn%2Fjwapp%2Fsys%2Fhomeapp%2Findex.do%3FforceCas%3D1"

internal fun schoolAddress(url:String,home:Boolean=false):Boolean=runCatching {
    val u=URI(url)
    u.scheme=="https" && u.rawAuthority==u.host && u.host in setOf(OFFICE_HOST,"zhlgd.whut.edu.cn") &&
        (!home || u.host==OFFICE_HOST && u.rawPath=="/jwapp/sys/homeapp/index.do")
}.getOrDefault(false)

@Serializable data class SchoolGrade(val name:String,val result:String,val credit:String,val term:String,val kind:String)
@Serializable data class AcademicSnapshot(
    val owner:String="",val auto:Boolean=false,val expired:Boolean=false,val attempt:Long=0,val issue:String="",
    val term:String="",val lessons:List<Course> = emptyList(),val exams:List<Course> = emptyList(),
    val unscheduled:List<String> = emptyList(),val grades:List<SchoolGrade> = emptyList(),
    val lessonTime:Long=0,val examTime:Long=0,val gradeTime:Long=0,
    val recover:Boolean=true,val partialAuth:Boolean=false,val lastRecoveryAttempt:Long=0,val lastRecovered:Long=0
) {
    val linked get()=owner.isNotEmpty()
    fun status()=when{
        expired && canRecover()->"等待恢复教务登录"
        expired->"需本人确认学校登录"
        issue.isNotEmpty()->issue
        !linked->"本科课表、考试安排与成绩"
        else->"$term · "+if(auto)"自动同步中" else "已暂停自动同步"
    }
}

internal enum class OfficeApi(val path:String) {
    SELF("homeapp/api/home/currentUser.do"),
    TERM("kcbcxby/modules/xskcb/cxxljc.do"),
    LESSONS("kcbcxby/modules/xskcb/cxxskcb.do"),
    EXAMS("wdkwapp/api/wdks/queryMyExamArrangeMent.do"),
    GRADES("cjcx/modules/cjcx/xscjcx.do");
    val url get()="https://$OFFICE_HOST/jwapp/sys/$path"
}
internal class OfficeExpired:Exception()
internal class OtherStudent:Exception()
internal typealias OfficeCall=suspend (OfficeApi,Map<String,String>)->JsonObject
private fun JsonObject.field(key:String,limit:Int=120):String {
    val text=(get(key) as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
    require(text.length<=limit && text.none{it.isISOControl()})
    return visibleText(text).trim().takeUnless{it=="null"}.orEmpty()
}
private fun JsonObject.required(key:String)=field(key).also{require(it.isNotBlank())}
private fun JsonObject.obj(key:String)=getValue(key).jsonObject
private fun JsonObject.rows(key:String,max:Int=500)=getValue(key).jsonArray.also{require(it.size<=max)}.map{it.jsonObject}
private fun JsonObject.module(name:String)=obj("datas").obj(name)
private suspend fun OfficeCall.identity():Pair<String,String>{
    val answer=this(OfficeApi.SELF,emptyMap())
    if(answer.field("code")=="401" || answer["datas"]==JsonNull)throw OfficeExpired()
    val user=answer.obj("datas")
    if(user.field("userId").isEmpty())throw OfficeExpired()
    val id=user.required("userId")
    val term=user.obj("welcomeInfo").required("xnxqdm")
    require(id.matches(Regex("[A-Za-z0-9_-]{3,40}")) && term.matches(Regex("20[0-9]{2}-20[0-9]{2}-[0-9]{1,2}")))
    return id to term
}
private fun Course.stamped():Course {
    val key=listOf(exam,onDay,start,end,name,place,teacher,memo).joinToString("\u0000")
    return copy(id="jw_"+stableHash(key))
}
private val chronological=compareBy<Course>({it.onDay},{it.start},{it.name})
private suspend fun OfficeCall.lessons(id:String,term:String,slots:List<Period>):List<Course>{
    val week=this(OfficeApi.TERM,mapOf("XN" to term.substringBeforeLast('-'),"XQ" to term.substringAfterLast('-')))
        .module("cxxljc").rows("rows").first().required("XQKSRQ")
    val first=monday(requireNotNull(parseDay(week.take(10))))
    val timetable=this(OfficeApi.LESSONS,mapOf("XH" to id,"XNXQDM" to term)).module("cxxskcb")
    val list=timetable.rows("rows")
    require((timetable.field("totalSize").toIntOrNull()?:list.size)==list.size)
    return buildList<Course> {
        for(r in list){
            val day=r.required("SKXQ").toInt()
            val a=r.required("KSJC").toInt()
            val b=r.required("JSJC").toInt()
            val weeks=r.required("SKZC")
            require(day in 1..7 && a in 1..slots.size && b in a..slots.size &&
                weeks.length<=64 && weeks.all{it=='0'||it=='1'} && '1' in weeks)
            val base=Course(name=r.required("KCM"),place=r.field("JASMC"),teacher=r.field("SKJS"),
                start=slots[a-1].start,end=slots[b-1].end,memo="本科教务 · 第 $a 至 $b 节")
            for(i in weeks.indices)if(weeks[i]=='1'){
                val stamp=first+7L*i+day-1
                require(size<1600 && stamp in 1..48000)
                add(base.copy(onDay=stamp).stamped())
            }
        }
    }.distinctBy{it.id}.sortedWith(chronological)
}

private val examSlot=Regex("""(20\d{2})[-年](\d{1,2})[-月](\d{1,2})日?(?:\[[^\]]+])?\s+(\d{1,2}:\d{2})\s*[-~至—]\s*(\d{1,2}:\d{2})""")
private suspend fun OfficeCall.exams(term:String):Pair<List<Course>,List<String>> {
    val raw=this(OfficeApi.EXAMS,mapOf("XNXQDM" to term))
    val obj=if("arranged" in raw)raw else raw.obj("datas")
    val pending=obj.rows("notArranged").map{it.required("KCM")}.toMutableList()
    val arranged=obj.rows("arranged").mapNotNull {r->
        val name=r.required("KCM")
        val time=r.field("KSSJMS")
        val match=examSlot.matchEntire(time)
        if(match==null){
            pending+=listOf(name,time).filter{it.isNotBlank()}.joinToString(" · ")
            return@mapNotNull null
        }
        val (y,m,d,a,b)=match.destructured
        val day=requireNotNull(parseDay("$y-"+m.padStart(2,'0')+"-"+d.padStart(2,'0')))
        val start=requireNotNull(parseClock(a))
        val end=requireNotNull(parseClock(b))
        require(end>start)
        val seat=r.field("ZWH")
        Course(name=name,exam=true,onDay=day,start=start,end=end,place=r.field("JASMC"),teacher=r.field("SKJS"),
            memo=if(seat.isBlank() || seat=="-")"本科教务考试" else "本科教务考试 · 座位 $seat").stamped()
    }
    return arranged.distinctBy{it.id}.sortedWith(chronological) to pending.distinct()
}

private suspend fun OfficeCall.grades():List<SchoolGrade> {
    val grades=mutableListOf<SchoolGrade>()
    val pages=hashSetOf<String>()
    var expected=-1
    for(page in 1..12){
        val result=this(OfficeApi.GRADES,mapOf("*json" to "1","*order" to "-XNXQDM,-KCH,-KXH",
            "pageNumber" to page.toString(),"pageSize" to "100",
            "querySetting" to """[{"name":"SFYX","builder":"m_value_equal","linkOpt":"AND","value":"1","builderList":"cbl_m_List"},{"name":"SHOWMAXCJ","builder":"equal","linkOpt":"AND","value":0,"builderList":"cbl_String"}]"""))
            .module("xscjcx")
        val rows=result.rows("rows",100)
        val total=result.field("totalSize").toIntOrNull()?:rows.size.also{require(rows.size<100 && page==1)}
        if(expected<0)expected=total
        require(total==expected && total in 0..1200 && pages.add(stableHash(rows.toString())))
        for(r in rows)grades+=SchoolGrade(r.required("KCM"),r.field("ZCJ",30).ifBlank{"待发布"},
            r.field("XF",12),r.field("XNXQDM_DISPLAY").ifBlank{r.field("XNXQDM")},r.field("KCXZDM_DISPLAY"))
        if(grades.size==expected)return grades
        require(rows.isNotEmpty() && grades.size<expected)
    }
    error("incomplete")
}

/** Personal JSON queries only. Re-check the identity before committing a whole batch. */
internal suspend fun AcademicSnapshot.readOffice(slots:List<Period>,at:Long,call:OfficeCall):AcademicSnapshot {
    val (id,sessionTerm)=call.identity()
    val key=stableHash("office-user|"+id)
    if(linked && owner!=key)throw OtherStudent()
    val prior=if(sessionTerm==term)this else copy(lessons=emptyList(),exams=emptyList(),
        unscheduled=emptyList(),lessonTime=0,examTime=0)
    var next=prior.copy(owner=key,term=sessionTerm,expired=false,attempt=at,issue="")
    val failed=mutableListOf<String>()
    var needsLogin=false
    suspend fun part(label:String,read:suspend ()->Unit) {
        try {read()}catch(e:CancellationException){throw e}
        catch(_:OfficeExpired){failed+=label;needsLogin=true}
        catch(_:Exception){failed+=label}
    }
    part("课表"){
        val rows=call.lessons(id,sessionTerm,slots)
        require(rows.isNotEmpty() || prior.lessons.isEmpty())
        next=next.copy(lessons=rows,lessonTime=at)
    }
    part("考试"){
        val (rows,waiting)=call.exams(sessionTerm)
        require(rows.isNotEmpty() || prior.exams.isEmpty() || waiting.isNotEmpty())
        next=next.copy(exams=rows,unscheduled=waiting,examTime=at)
    }
    part("成绩"){
        val rows=call.grades()
        require(rows.isNotEmpty() || prior.grades.isEmpty())
        next=next.copy(grades=rows,gradeTime=at)
    }
    if(call.identity()!=(id to sessionTerm))throw OtherStudent()
    // A single service may ask for a separate grant while the main session is
    // still valid. Keep successful sections only after the final identity check.
    if(needsLogin && failed.size==3)throw OfficeExpired()
    val problem=when{
        failed.isEmpty()->""
        needsLogin->failed.joinToString("、")+"未更新，请重新验证学校账号"
        else->failed.joinToString("、")+"未更新，请核对网络或教务访问权限"
    }
    return next.copy(issue=problem,partialAuth=needsLogin)
}

internal fun AcademicSnapshot.additions(d:Data,exam:Boolean):List<Course>{
    if(expired || attempt==0L || (if(exam)examTime else lessonTime)!=attempt)return emptyList()
    val rows=if(exam)exams else lessons
    val ids=d.courses.mapTo(hashSetOf()){it.id}
    return rows.filter{r->r.id !in ids && d.classes(r.onDay).none{it.name==r.name && it.exam==r.exam &&
        it.start==r.start && it.end==r.end && (it.place==r.place || it.place.isBlank() || r.place.isBlank())}}
}
internal fun Data.acceptAcademic(preview:Data,s:AcademicSnapshot,exam:Boolean,selected:Set<String>):Data {
    require(term==preview.term && courses==preview.courses){"课表已更新，请重新核对"}
    val rows=s.additions(this,exam).filter{it.id in selected}
    require(rows.isNotEmpty() && rows.size==selected.size && courses.size+rows.size<=4000){"请重新核对课表"}
    return revise("本科教务 · 加入 ${rows.size} 次",emptyList(),rows)
}
