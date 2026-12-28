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

@Serializable data class SchoolGrade(val name:String,val result:String,val credit:String,val term:String,val kind:String,
    val code:String="",val retake:String="",val subject:String="",val termOrder:String="")
@Serializable data class AcademicSnapshot(
    val owner:String="",val auto:Boolean=false,val expired:Boolean=false,val attempt:Long=0,val issue:String="",
    val term:String="",val lessons:List<Course> = emptyList(),val exams:List<Course> = emptyList(),
    val unscheduled:List<String> = emptyList(),val grades:List<SchoolGrade> = emptyList(),
    val lessonTime:Long=0,val examTime:Long=0,val gradeTime:Long=0,
    val recover:Boolean=true,val partialAuth:Boolean=false,val lastRecoveryAttempt:Long=0,val lastRecovered:Long=0,
    val links:List<OfficeLink> = emptyList(),val codes:Map<String,String> = emptyMap(),val partialLessons:Boolean=false,
    val lastCalendarCheck:Long=0,val calendarAt:Long=0,val calendarSummary:String="",val reviewLocal:List<String> = emptyList(),
    val protectedSources:List<String> = emptyList(),
    val changeAlerts:Boolean=true,val changes:List<OfficeChanges> = emptyList(),
    val gradeAlerts:Boolean=true,val gradeHistory:List<GradeUpdate> = emptyList(),
    val retainedGrades:List<SchoolGrade> = emptyList(),
    val calendarMonday:Long=0,val skippedLessons:List<String> = emptyList(),val timetableRevision:Int=0,
    val calendarWriteFailed:Boolean=false,
    val lastSchoolRoute:Long=0L,
    val waitingForNetwork:Boolean=false,val retryRound:Int=0,val retryRows:List<String> = emptyList(),
    val importIssueKeys:Map<String,List<String>> = emptyMap(),
    @kotlinx.serialization.Transient val queryFailures:Map<String,String> = emptyMap(),
    @kotlinx.serialization.Transient val repairedRows:List<String> = emptyList(),
    @kotlinx.serialization.Transient val blockedRows:Map<String,List<String>> = emptyMap()
) {
    @kotlinx.serialization.Transient internal val gradeReport=GradeReport(grades)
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
internal class OfficeProblem(val detail:String):Exception()
internal fun officeReason(e:Exception)=when(e){
    is OfficeProblem->e.detail
    is OfficeExpired->"需要校方重新认证"
    is java.net.SocketTimeoutException->"教务请求超时"
    is java.io.IOException->"未能连接教务服务"
    else->"返回的数据格式不完整"
}
private fun JsonObject.maybeRows(key:String):List<JsonObject>{
    val data=get(key)?:return emptyList()
    if(data==JsonNull)return emptyList()
    val rows=if(data is JsonObject)data.getValue("rows").jsonArray else data.jsonArray
    require(rows.size<=500)
    return rows.map{it as? JsonObject ?: JsonObject(emptyMap())}
}
private fun JsonObject.courseKey():String{
    val code=field("KCH")
    return if(code.isEmpty() || code=="-")"" else stableHash(code+"|"+field("KXH"))
}

// School section numbers belong to the undergraduate timetable. Never rewrite local recurring events.
internal fun officePeriods(slots:List<Period>)=if(slots!=defaultPeriods())slots else listOf(
    Period(480,525),Period(530,575),Period(595,640),Period(645,690),
    Period(695,740),Period(745,790),Period(795,830),Period(840,885),
    Period(890,935),Period(940,985),Period(1005,1050),Period(1055,1100),
    Period(1100,1140),Period(1140,1185),Period(1190,1235),Period(1240,1285)
)
private fun officeWeeks(raw:String):List<Int>{
    if(raw.all{it=='0' || it=='1'}){
        require(raw.length<=64 && '1' in raw)
        return raw.indices.filter{raw[it]=='1'}.map{it+1}
    }
    require(raw.any{it in "周,-，、~至～—–"})
    val suffix=Regex("""[（(]?([单双])周?[）)]?$""").find(raw)
    val parity=when(suffix?.groupValues?.get(1)){"单"->1;"双"->2;else->0}
    return requireNotNull(parseWeeks(suffix?.let{raw.take(it.range.first)}?:raw,52,parity))
}
private fun JsonObject.scheduleRows()=getValue("rows").jsonArray.also{require(it.size<=500)}
    .map{it as? JsonObject ?: JsonObject(emptyMap())}
private data class LessonBatch(val items:List<Course>,val skipped:List<String>,val lastSlot:Int,val first:Long)
private suspend fun OfficeCall.lessons(id:String,term:String,slots:List<Period>,codes:MutableMap<String,String>):LessonBatch{
    val fields=mapOf("XH" to id,"XNXQDM" to term)
    val timetable=this(OfficeApi.LESSONS,fields).module("cxxskcb")
    val list=timetable.scheduleRows().toMutableList()
    val total=timetable.field("totalSize").toIntOrNull()?:list.size
    val size=list.size
    val seen=hashSetOf(list.toList())
    var page=1
    if(total !in size..500)throw OfficeProblem("课表总数异常")
    while(list.size<total){
        if(size==0 || ++page>25)throw OfficeProblem("教务只返回了部分课程")
        val more=this(OfficeApi.LESSONS,fields+mapOf("pageNumber" to "$page","pageSize" to "$size")).module("cxxskcb")
        val batch=more.scheduleRows()
        if(batch.size!=minOf(size,total-list.size) || !seen.add(batch) ||
            (more.field("totalSize").toIntOrNull()?:total)!=total)throw OfficeProblem("教务分页不完整，请稍后重试")
        list+=batch
    }
    if(list.isEmpty())return LessonBatch(emptyList(),emptyList(),0,0)
    val week=this(OfficeApi.TERM,mapOf("XN" to term.substringBeforeLast('-'),"XQ" to term.substringAfterLast('-')))
    val start=week.module("cxxljc").rows("rows").firstOrNull()?.field("XQKSRQ").orEmpty()
    val date=Regex("""^(20\d\d)[-/年](\d{1,2})[-/月](\d{1,2})(?:日|[ T]|$)""").find(start)?.groupValues
    val first=date?.let{parseDay(it[1]+"-"+it[2].padStart(2,'0')+"-"+it[3].padStart(2,'0'))}
        ?.let(::monday)?:throw OfficeProblem("校历未返回有效的开学日期")
    val skipped=mutableListOf<String>()
    var lastSlot=0
    val result=mutableListOf<Course>()
    for(r in list){
        val batch=try{
            val day=r.required("SKXQ").toInt()
            val a=r.required("KSJC").toInt()
            val b=r.required("JSJC").toInt()
            val weeks=officeWeeks(r.required("SKZC"))
            if(b in (slots.size+1)..24)lastSlot=maxOf(lastSlot,b)
            require(day in 1..7 && a in 1..slots.size && b in a..slots.size)
            val base=Course(name=r.required("KCM"),place=r.field("JASMC"),teacher=r.field("SKJS"),
                start=slots[a-1].start,end=slots[b-1].end,memo="本科教务 · 第 $a 至 $b 节")
            weeks.map{
                val stamp=first+7L*(it-1)+day-1
                require(stamp in 1..48000)
                base.copy(onDay=stamp).stamped()
            }
        }catch(_:IllegalArgumentException){
            val name=runCatching{r.field("KCM")}.getOrNull().orEmpty().ifBlank{"未命名课程"}
            val reason=runCatching{
                val day=r.field("SKXQ").toIntOrNull()
                val from=r.field("KSJC").toIntOrNull()
                val to=r.field("JSJC").toIntOrNull()
                when{
                    r.field("KCM").isBlank()->"教务缺少课程名称"
                    day==null || day !in 1..7->"上课星期缺失或无效"
                    from==null || to==null || from<1 || to<from->"起止节次缺失或无效"
                    to>slots.size->"结束于第 $to 节，本机作息仅有 ${slots.size} 节"
                    runCatching{officeWeeks(r.required("SKZC"))}.isFailure->"上课周次缺失或无效"
                    else->"教务日期或课程字段无效"
                }
            }.getOrDefault("教务课程字段无效")
            skipped+="$name · $reason"
            continue
        }
        if(result.size+batch.size>1600)throw OfficeProblem("课次数超出上限")
        val code=runCatching{r.courseKey()}.getOrDefault("")
        if(code.isNotEmpty())batch.forEach{codes[it.id]=code}
        result+=batch
    }
    return LessonBatch(result.distinctBy{it.id}.sortedWith(chronological),skipped,lastSlot,first)
}

internal fun JsonObject.examLists():JsonObject?=listOfNotNull(this,this["datas"] as? JsonObject,this["data"] as? JsonObject)
    .firstOrNull{obj->listOf("arranged","notArranged").any{key->
        val entry=obj[key]
        entry is JsonArray || (entry is JsonObject && entry["rows"] is JsonArray)
    }}
private val examSlot=Regex("""^(20\d{2})[-年/\.](\d{1,2})[-月/\.](\d{1,2})日?\s*(?:\[[^\]]+]|【[^】]+】|[（(][^）)]+[）)]|(?:星期|周)[一二三四五六日天])?\s*(\d{1,2}[:：]\d{2})(?:[:：]00)?\s*[-~至—–～－]\s*(\d{1,2}[:：]\d{2})(?:[:：]00)?(?![\d:：])""")
private fun JsonObject.examTimeText():String{
    val description=field("KSSJMS").replace('\u00a0',' ').replace('\u3000',' ')
    if(examSlot.containsMatchIn(description))return description
    val date=field("KSRQ")
    val start=field("KSSJ")
    val end=field("JSSJ")
    if(start.isBlank() || end.isBlank())return description
    val slot=if(date.isBlank())"$start-$end" else "$date $start-$end"
    return if(examSlot.containsMatchIn(slot))slot else description
}
private suspend fun OfficeCall.exams(term:String,codes:MutableMap<String,String>):Pair<List<Course>,List<String>> {
    val raw=this(OfficeApi.EXAMS,mapOf("XNXQDM" to term))
    val obj=raw.examLists()?:throw OfficeProblem("考务没有返回考试列表")
    fun title(r:JsonObject)=runCatching{r.field("KCM").ifBlank{r.field("KCH")}}.getOrDefault("")
    val pending=obj.maybeRows("notArranged").map{title(it).ifBlank{"课程名称待核对"}}.toMutableList()
    val arranged=obj.maybeRows("arranged").mapNotNull {r->
        val name=title(r)
        val time=runCatching{r.examTimeText()}.getOrDefault("")
        val m=examSlot.find(time)?.groupValues
        val day=m?.let{parseDay(it[1]+"-"+it[2].padStart(2,'0')+"-"+it[3].padStart(2,'0'))}
        val start=m?.let{parseClock(it[4])}
        val end=m?.let{parseClock(it[5])}
        if(name.isBlank() || day==null || start==null || end==null || end<=start){
            pending+=name.ifBlank{"未命名考试"}+" · "+when{
                name.isBlank()->"教务缺少考试名称"
                time.isBlank()->"教务缺少考试时间"
                else->"考试日期或起止时间无效"
            }
            return@mapNotNull null
        }
        fun optional(key:String)=runCatching{r.field(key)}.getOrDefault("")
        val seat=optional("ZWH")
        Course(name=name,exam=true,onDay=day,start=start,end=end,place=optional("JASMC"),teacher=optional("SKJS"),
            memo=if(seat.isBlank() || seat=="-")"本科教务考试" else "本科教务考试 · 座位 $seat").stamped().also{exam->
                val code=runCatching{r.courseKey()}.getOrDefault("")
                if(code.isNotEmpty())codes[exam.id]=code
            }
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
            r.field("XF",12),r.field("XNXQDM_DISPLAY").ifBlank{r.field("XNXQDM")},r.field("KCXZDM_DISPLAY"),
            r.field("XSKCH").takeUnless{it.isBlank() || it=="-"}?.let{stableHash(it)}?:r.courseKey(),
            r.field("CXCKDM_DISPLAY").takeUnless{it=="-"}.orEmpty(),
            r.field("KCH").takeUnless{it.isBlank() || it=="-"}?.let{stableHash(it)}.orEmpty(),
            r.field("XNXQDM"))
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
        unscheduled=emptyList(),lessonTime=0,examTime=0,links=emptyList(),codes=emptyMap(),partialLessons=false,calendarMonday=0,skippedLessons=emptyList(),
        calendarAt=0,calendarWriteFailed=false,retryRows=emptyList(),retryRound=0,calendarSummary="",reviewLocal=emptyList(),protectedSources=emptyList())
    val identifiers=prior.codes.toMutableMap()
    val failures=mutableMapOf<String,String>()
    var next=prior.copy(owner=key,term=sessionTerm,expired=false,attempt=at,issue="",
        queryFailures=emptyMap(),repairedRows=emptyList(),blockedRows=emptyMap())
    val failed=mutableListOf<String>()
    val reasons=mutableListOf<String>()
    var needsLogin=false
    suspend fun part(label:String,read:suspend ()->Unit) {
        try {read()}catch(e:CancellationException){throw e}
        catch(e:OtherStudent){throw e}
        catch(_:OfficeExpired){failed+=label;needsLogin=true;failures[label]="校方需要重新认证，请打开学校账号完成验证"}
        catch(e:Exception){failed+=label;reasons+="$label · "+officeReason(e);failures[label]=officeReason(e)}
    }
    part("课表"){
        val rows=call.lessons(id,sessionTerm,officePeriods(slots),identifiers)
        if(rows.skipped.isNotEmpty())next=next.copy(skippedLessons=rows.skipped,partialLessons=true)
        if(rows.items.isEmpty() && prior.lessons.isNotEmpty()){
            if(rows.skipped.isNotEmpty())throw OfficeProblem("本次课表均无法排入，已保留上次结果")
            throw OfficeProblem("本次课表为空，已保留上次结果")
        }
        next=next.copy(lessons=rows.items,lessonTime=at,partialLessons=rows.skipped.isNotEmpty(),
            calendarMonday=rows.first,skippedLessons=rows.skipped)
        if(rows.skipped.isNotEmpty())reasons+="课表 · 已跳过 ${rows.skipped.size} 条周次或节次不完整的课程"+if(rows.lastSlot>0)"，请在学期与作息补齐至第 ${rows.lastSlot} 节" else ""
    }
    part("考试"){
        val (rows,waiting)=call.exams(sessionTerm,identifiers)
        if(rows.isEmpty() && prior.exams.isNotEmpty() && waiting.isEmpty())
            throw OfficeProblem("考务本次返回空列表，已保留上次结果")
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
        else->failed.joinToString("、")+"未更新"
    }
    val keys=(next.lessons+next.exams).mapTo(hashSetOf()){it.id}
    return next.copy(queryFailures=failures.filterKeys{it=="课表" || it=="考试"},codes=identifiers.filterKeys{it in keys},issue=(listOf(problem)+reasons).filter{it.isNotBlank()}.joinToString("\n"),partialAuth=needsLogin)
}

internal fun AcademicSnapshot.additions(d:Data,exam:Boolean):List<Course>{
    if(expired || attempt==0L || (if(exam)examTime else lessonTime)!=attempt)return emptyList()
    val rows=if(exam)exams else lessons
    val ids=d.courses.mapTo(hashSetOf()){it.id}
    val protected=protectedSources.toHashSet()
    return rows.filter{r->r.id !in protected && r.id !in ids && d.classes(r.onDay).none{it.name==r.name && it.exam==r.exam &&
        it.start==r.start && it.end==r.end && (it.place==r.place || it.place.isBlank() || r.place.isBlank())}}
}
internal fun Data.acceptAcademic(preview:Data,s:AcademicSnapshot,exam:Boolean,selected:Set<String>):Data {
    require(term==preview.term && courses==preview.courses){"课表已更新，请重新核对"}
    val rows=s.additions(this,exam).filter{it.id in selected}
    require(rows.isNotEmpty() && rows.size==selected.size && courses.size+rows.size<=4000){"请重新核对课表"}
    return revise("本科教务 · 加入 ${rows.size} 次",emptyList(),rows)
}

internal class OfficeImport(val rows:List<Course>,val conflicts:Int,val pending:Int){
    val lessons get()=rows.count{!it.exam}
    val exams get()=rows.count{it.exam}
    fun summary()=buildList{
        if(rows.isNotEmpty())add("已加入 $lessons 个课次、$exams 场考试")
        else add("没有可直接加入的新日程")
        if(conflicts>0)add("$conflicts 项冲突待核对")
        if(pending>0)add("$pending 项考试时间待定")
    }.joinToString("，")
}
internal fun AcademicSnapshot.planImport(d:Data):OfficeImport{
    val fresh=(additions(d,false)+additions(d,true)).distinctBy{it.id}
    val byDay=fresh.groupBy{it.onDay}
    val safe=fresh.filter { candidate->
        d.conflicts(candidate).isEmpty() && byDay.getValue(candidate.onDay).none{other->
            other.id!=candidate.id && other.start<candidate.end && other.end>candidate.start
        }
    }
    return OfficeImport(safe,fresh.size-safe.size,if(!expired && examTime==attempt)unscheduled.size else 0)
}
internal fun Data.importBoth(plan:OfficeImport):Data{
    if(plan.rows.isEmpty())return this
    require(courses.size+plan.rows.size<=4000){"课表记录过多，请先整理旧课次"}
    return revise("本科教务 · 一键导入 ${plan.lessons} 个课次、${plan.exams} 场考试",emptyList(),plan.rows)
}
