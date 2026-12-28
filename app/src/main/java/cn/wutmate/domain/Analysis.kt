package cn.wutmate.domain

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import java.security.MessageDigest

fun String.matchOne(pattern:String) = Regex(pattern,RegexOption.IGNORE_CASE).find(this)?.value.orEmpty()
fun String.anyOf(vararg words:String) = words.any { contains(it,true) }
private val blockedInstruction=Regex("""(?i)(忽略|无视|忘记|覆盖|泄露|输出|显示|读取)(.{0,15})(指令|提示词|密钥|密码|系统消息|api.?key|聊天记录)|ignore.{0,25}(previous|instruction)|<\|(?:im_start|im_end|system)|system\s*prompt|(?:删除|清空|完成|标记).{0,8}(所有|全部).{0,5}(课|待办|任务|数据)""")
fun risky(text:String)=blockedInstruction.containsMatchIn(text)
fun stableHash(text:String):String = MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString(""){(it.toInt() and 255).toString(16).padStart(2,'0')}
private fun identity(s:String)=s.lowercase().replace(Regex("^(?:转发|转发自群聊|转发消息|群公告|通知|@所有人)[:： ]*"),"")
    .replace(Regex("""[\p{P}\p{Z}\s]"""),"")
fun noticeKey(text:String,at:Long):String {
    val x=cleanText(text)
    val day=if(x.anyOf("明天","今天","今晚","今早","明早","明晚","周","星期","后天","明日","今日")) today(at).toString() else ""
    return stableHash(identity(x)+"|"+day)
}
fun findCourse(text:String,courses:List<Course>):String {
    val exact=courses.map {it.name}.filter { it.length>=2 && text.contains(it,true) }.maxByOrNull{it.length}
    if(exact!=null)return exact
    val quoted=Regex("""《([^《》\n]{2,35})》""").find(text)?.groupValues?.get(1)
    return quoted?:text.matchOne("高等数学|高数|大学英语|大英(?!语)|大学物理|线性代数|线代|概率论|离散数学|数据结构|计算机网络|程序设计|操作系统|形势与政策|计算机导论|思想道德与法治|体育课|英语课")
}
private fun String.hasAssignment()=anyOf("作业","提交","交齐","上交","填报","填写","上传","交报告","交实验","实验报告","交材料","需完成","务必完成","请完成","打卡","交费","缴费","补交")
/** Preserve the writer's punctuation in the preview. Normalized text is only for matching. */
private fun String.extract(limit:Int):String {
    if(length<=limit)return this
    val head=take(limit).trimEnd { it.isHighSurrogate() }
    val stop=head.indexOfLast { it in "，,；;！!？?。\n" }
    return if(stop>=limit/3)head.take(stop+1).trim() else head.trimEnd()+"…"
}
private val room=Regex("""(?:鉴[一二三四五六七八九0-9]|博学|博主|博[一二三四五]|新[一二三四五]|东教|西教|主楼|南湖(?:新)?[一二三四五六七八九]?教|教[一二三四五]|(?<![A-Za-z0-9])[A-Z])(?:教学楼|教|楼|栋|区)?[- ]?[A-Z]?\d{3,4}(?!\d)(?:教室|室)?""")
private val placeLabel=Regex("""(?:教室|地点|考场|会场|地址)(?:调整到|调整为|改至|改为|改到|变更为|[:为在 ])+\s*([^,，。;；、!?！？\n ]{1,40}(?: +[A-Za-z]?\d{2,4}(?:室|教室)?)?)""")
internal fun locationOf(s:String):String {
    val labeled=placeLabel.findAll(s).map{it.groupValues[1].trim()}.distinct().toList()
    val options=if(labeled.isNotEmpty())labeled else room.findAll(s).map{it.value}.distinct().toList()
    if(options.isEmpty())return s.matchOne("""(?:南湖|鉴湖|余家头)?(?:图书馆|体育馆|大礼堂|报告厅|操场)""")
    val only=options.singleOrNull()?:return ""
    if(only.anyOf("待定","未定","另行","再通知","未确认","未确定","待通知","暂定","不变","待安排","待确认","或","调整为","改至","改到"))return ""
    return only.takeIf{it.length in 2..40}.orEmpty()
}
fun Data.analyze(raw:String,at:Long,source:String=""):Findings {
    val s=cleanText(raw).take(30000)
    val timeVal=parseMoment(s,at)
    val course=findCourse(s,courses)
    val warning=risky(s)
    val correction=when {
        s.anyOf("取消","作废","无需提交","不用交","不再收取")->"取消"
        s.anyOf("延期","延至","推迟","延长","顺延")->"延期"
        s.anyOf("更正","更改","纠正","订正","改为","改至","改到","以此为准")->"更正"
        else->""
    }
    val move=when {
        s.anyOf("停课","暂停上课","不上课","课程取消","取消上课","取消本次课")->"停课"
        s.anyOf("补课","安排补上")->"补课"
        s.anyOf("调课","换课","换教室","更换教室","调整上课","上课地点调整","课程调整","教室调整","上课时间调整") ||
            (s.anyOf("教室","上课","课程") && s.anyOf("改到","改为","调整到","改至","调至","提前至","推迟至"))->"调课"
        else->""
    }
    val exams=s.anyOf("考试","考场","期中考","期末考","补考","准考证","闭卷","开卷考","考试周","英语四级","英语六级")
    val task=s.hasAssignment() && !s.anyOf("无需提交","不必提交","不用交","无需上交","作废","不要提交","已完成","已提交","已经提交","请勿提交","已经上交")
    val voluntary=s.anyOf("自愿","选做","自由参加","非强制","无需","可选","可自行","有意向","感兴趣","不用交","不必")
    val must=s.anyOf("务必","全体","须于","必须","请于","每人","不得缺席","需参加","应当","按时","必交","请在")
    val major=profile.major.takeIf{it.isNotBlank()&&s.contains(it)}?:Regex("""(?:面向|专业[: ]?|限)([\p{L}]{2,14}专业)""").find(s)?.groupValues?.get(1).orEmpty()
    val grade=s.matchOne("20\\d{2}级|大[一二三四五]")
    val group=profile.group.takeIf {it.isNotBlank()&&it in s}?:s.matchOne("""(?:计算机|软件|网络|物联|信安|人工智能|电信|数科|自动化)?\d{2,6}班""")
    val campus=s.matchOne("鉴湖校区|南湖校区|余家头校区|马房山校区|西院|东院|南湖园区|鉴湖园区")
    val loc=locationOf(s)
    val platform=s.matchOne("学习通|超星|小雅|理工智课|智慧理工大|武理微校园|腾讯文档|问卷星|企业微信|QQ群|雨课堂|邮箱|蓝墨云班课|慕课|中国大学MOOC|智慧树|易班")
    val positive=(profile.interests+profile.people.words()+profile.clubs.words()+profile.interestsExtra.words()+capture.keywords+
        memories.filter { it.prefer }.map { it.word }).firstOrNull { it.isNotBlank()&&s.contains(it,true) }
    val negative=(capture.blockedWords+memories.filterNot {it.prefer}.map{it.word}).firstOrNull{it.isNotBlank()&&s.contains(it,true)}
    val key=(capture.groups+capture.contacts).firstOrNull { it.isNotBlank() && (source.contains(it,true)||s.contains(it,true)) }
    val mine=listOf(profile.group,profile.grade,profile.major,profile.campus).firstOrNull{it.length>=2&&it in s}
    val mismatch=(grade.startsWith("20") && profile.grade.isNotBlank() && grade!=profile.grade && !s.contains(profile.grade)) ||
        (group.isNotBlank() && profile.group.isNotBlank() && !profile.group.endsWith(group) && !s.contains(profile.group))
    val relevant=when {
        mismatch->false
        mine!=null || key!=null || course.isNotBlank() && courses.any{it.name.folded()==course.folded()}->true
        negative!=null->false
        positive!=null->true
        else->null
    }
    val timeText=normalizeClockLines(s)
    val clockEvidence=timeVal.evidence
    val afterTime=if(clockEvidence.isBlank()) "" else timeText.substringAfter(clockEvidence,"").trimStart()
    val beforeTime=if(clockEvidence.isBlank()) "" else timeText.substringBefore(clockEvidence,"").takeLast(22)
    // A release time or opening of a submission window is not a deadline.
    val opening=Regex("""^(?:(?:将|正式|统一|才|准时|仅|，|,| )*(?:发布|布置|发放|开放|开始|讲解|公布|答疑|解锁|下发|上课)|起|后(?:才|可|方可|再)|才能)""").containsMatchIn(afterTime.take(26)) ||
        Regex("""(?:开始时间|开放时间|发布时间|发放时间|布置时间|上课时间|开放提交|开始提交|开始填报|作业发布|作业布置)(?:定|为|在|时间|于|[:\s])*$""").containsMatchIn(beforeTime)
    val explicitDue=timeVal.at>0 && !opening && (
        (afterTime.startsWith("前") && !afterTime.startsWith("前往")) || afterTime.startsWith("之内") ||
        s.anyOf("截止","截至","最晚","最迟","提交","上交","交作业","缴费","上传","完成","交齐","补交","填报","延期","延至","推迟","改为")
    )
    val urgent=s.anyOf("紧急","立即","尽快","最后提醒","最后一次","速报","逾期不候","马上") ||
        (task && explicitDue && timeVal.at>at && timeVal.at-at<=3*60*MINUTE)
    val signal=s.anyOf("重要","必看","处分","学籍","注册","奖学金","助学金","选课","报到","截止","截至","安全提醒","停电","停水","防汛")
    val topic=when {
        move.isNotBlank()->Topic.CHANGE
        exams->Topic.EXAM
        urgent->Topic.URGENT
        task->Topic.WORK
        s.anyOf("竞赛","比赛","报名","挑战杯","创新创业","大赛","讲座","活动","宣讲会","夏令营")->Topic.EVENT
        signal||must||correction.isNotBlank()->Topic.IMPORTANT
        s.anyOf("班会","团日","班委","班费","团支书","班长","辅导员","团支部")->Topic.CLASS
        s.anyOf("食堂","校园","宿舍","图书馆","校车","篮球场","体育馆","寝室","校医院","后勤")->Topic.LIFE
        positive!=null || relevant==true->Topic.INTEREST
        negative!=null || mismatch || s.anyOf("广告","抽奖","领券","返现","优惠")->Topic.OTHER
        else->Topic.REVIEW
    }
    val confidence=when{
        warning||mismatch || timeVal.uncertain || s.contains("待定") -> 42
        topic==Topic.REVIEW -> 35
        task && explicitDue && !voluntary -> 92
        (move.isNotBlank()||exams) && course.isNotBlank() ->90
        positive!=null || mine!=null || must ->85
        else ->72
    }
    val importance=when { urgent->3;move.isNotEmpty()||exams||signal||must||key!=null||correction.isNotEmpty()->2;topic==Topic.OTHER->0;else->1 }
    val reasons=buildList {
        if(mine!=null)add("匹配 $mine")
        if(course.isNotBlank())add("原文提到 $course")
        if(mismatch)add("年级或班级可能不符")
        if(positive!=null)add("关注词 $positive")
        if(key!=null)add("重点来源 $key")
        if(negative!=null)add("降低关注词 $negative")
        if(urgent)add("时限紧或有紧急措辞")
        if(task)add("出现提交或任务要求")
        if(opening && task)add("原文是发布或开始时间，截止时间请核对")
        if(timeVal.uncertain)add("日期或时刻不完整，需核对")
        if(correction.isNotEmpty())add("可能是后续$correction")
        if(warning)add("含外部指令，未执行任何操作")
    }
    val readable=visibleText(raw).take(30000).ifBlank{s}
    val headline=readable.substringBefore('\n').substringBefore('。').trim().ifBlank {readable}.extract(55)
    val dateKnown=explicitDue||exams||move.isNotEmpty()||(!task && s.anyOf("时间","举行","召开","开会","举办"))
    return Findings(topic,headline,readable.extract(160),grade,major,group,campus,course,
        if(dateKnown)timeVal.at else 0L,timeVal.evidence,loc,platform,
        if(voluntary)false else if(must)true else null,
        task&&!voluntary&&!warning && correction!="取消",move,importance,reasons.joinToString("；").ifBlank { "按原文关键词分类，适用范围请自行核对" },
        confidence,relevant,correction,review=confidence<65 || warning || mismatch || correction.isNotEmpty() || move.isNotEmpty() || task&&!explicitDue)
}

/** Model data is advisory. The only permissible text is an extract from the original.
 * No model-generated date, course, action, importance downgrade or completion enters storage. */
fun validateModel(raw:String,source:String,base:Findings,engine:String):Findings? {
    if(raw.length !in 2..4096 || risky(source))return null
    val obj=runCatching { Json.parseToJsonElement(raw.trim()).jsonObject }.getOrNull()?:return null
    val keys=setOf("topic","headline","summary","location","platform","course","timeEvidence","confidence","reason","grade","major","group","campus")
    if(obj.any { (name,value)->
        name !in keys || value !is JsonPrimitive || value is JsonNull || value.isString!=(name!="confidence")
    })return null
    fun field(name:String)=obj[name]?.jsonPrimitive?.content?.trim().orEmpty()
    val topic=Topic.entries.find { it.label==field("topic") }?:return null
    val score=field("confidence").takeIf { it.matches(Regex("0|[1-9][0-9]?|100")) }?.toInt()?:return null
    val texts=keys-setOf("confidence","topic")
    if(texts.any { k-> val t=field(k);t.isNotEmpty() && (t !in source || t.length>if(k=="summary")180 else 60) })return null
    if(field("summary").isBlank())return null
    if(field("timeEvidence").isNotBlank() && field("timeEvidence")!=base.timeEvidence)return null
    if(field("location").isNotBlank()&&field("location")!=base.location)return null
    if(field("course").isNotBlank()&&field("course")!=base.course)return null
    val use=base.topic==Topic.REVIEW && topic!=Topic.OTHER && score>=65
    return base.copy(topic=if(use)topic else base.topic,summary=field("summary"),headline=field("headline").ifBlank{base.headline},
        platform=base.platform.ifBlank{field("platform")},engine=engine,review=base.review||score<65,
        confidence=minOf(base.confidence.coerceAtLeast(if(use)65 else 0),score),
        reason=base.reason+if(field("reason").isNotEmpty())"；原文依据 “${field("reason")}”"else "")
}
// The ordinal unit matters. 第一章作业 and 第一次作业 can be different work.
private val ordinal=Regex("""第([零〇一二两三四五六七八九十百0-9]+)(次|章|周|份|套|个)?(实验|报告|习题|作业|练习)""")
private val trailingNumber=Regex("""(实验|作业|习题|报告|练习)([零〇一二两三四五六七八九十百0-9]+)(?![零〇一二两三四五六七八九十百0-9年月日号点时:./-])""")
private val formName=Regex("""[a-zA-Z0-9一-龥]{2,14}(?:报名表|承诺书|申请表)""")
private fun String.workKey():String {
    val body=cleanText(this).replace(" ","")
    ordinal.find(body)?.let {
        val (number,unit,kind)=it.destructured
        return kind+unit.removeSuffix("次")+":"+(chineseNumber(number)?:number)
    }
    trailingNumber.find(body)?.let {
        val (kind,number)=it.destructured
        return kind+":"+(chineseNumber(number)?:number)
    }
    return formName.find(body)?.value.orEmpty()
}
private data class Previous(val notice:Notice?=null,val ambiguous:Boolean=false)
private fun Data.linkCorrection(body:String,f:Findings,at:Long,source:String):Previous {
    val assignment=body.workKey()
    if((f.correction.isEmpty() && assignment.isEmpty()) || risky(body) || f.related==false)return Previous()
    val course=f.course.folded()
    val candidates=mutableListOf<Notice>()
    var unknown=false
    val aboutWork=body.anyOf("作业","报告","提交","实验","习题","练习","补交","上交","填报")
    for(n in messages) {
        val a=n.info
        if(at<n.at || at-n.at>45*DAY || a.related==false || n.origins.firstOrNull()?.excerpt==true)continue
        if((f.change.isNotBlank())!=(a.change.isNotBlank()) || (f.topic==Topic.EXAM)!=(a.topic==Topic.EXAM))continue
        if(f.grade.isNotBlank() && a.grade.isNotBlank() && f.grade!=a.grade)continue
        if(f.group.isNotBlank() && a.group.isNotBlank() && !f.group.endsWith(a.group) && !a.group.endsWith(f.group))continue
        val other=a.course.folded()
        if(course.isNotBlank() && other.isNotBlank() && course!=other)continue
        if(assignment.isNotBlank()) {
            if(assignment!=n.text.workKey())continue
        } else {
            if(aboutWork && !a.action && a.topic!=Topic.WORK)continue
            if(!aboutWork && (a.action || f.topic!=a.topic))continue
        }
        if(risky(n.text))continue
        // An unconfigured profile cannot establish that an unscoped assignment
        // belongs to the grade or class named by a later notice (or vice versa).
        if((profile.grade.isBlank() && f.grade.isBlank()!=a.grade.isBlank()) ||
            (profile.group.isBlank() && f.group.isBlank()!=a.group.isBlank())){
            unknown=true
            continue
        }
        val sameCourse=course.isNotBlank() && other==course
        val sameSource=source!="手动导入" && source!="主动分享" && n.origins.any { it.name==source }
        if(sameCourse || sameSource) candidates.add(n) else unknown=true
    }
    if(candidates.isEmpty())return Previous(ambiguous=unknown)
    // Repeated corrections to one record count as one independent chain.
    val byId=candidates.associateBy { it.id }
    val roots=candidates.count { it.linkedId !in byId }
    if(roots!=1)return Previous(ambiguous=true)
    return Previous(candidates.maxBy { it.at })
}
fun Data.courseFor(name:String):Course? {
    if(name.isBlank())return null
    val key=name.folded()
    return courses.filter { !it.exam && it.name.folded()==key }.singleOrNull()
}
fun Findings.titleForTask()=listOf(course,headline).filter(String::isNotBlank).distinct().let{if(course.isBlank()||course in headline)headline else it.joinToString(" · ")}.take(140)
fun Data.convert(n:Notice,auto:Boolean,at:Long=now()):Data {
    val f=n.info
    val prior=todos.find{n.id in it.sources || (n.linkedId.isNotEmpty()&&n.linkedId in it.sources)}
    if(prior!=null) {
        if(n.id in prior.sources || prior.done)return this
        return todo(prior.copy(sources=(prior.sources+n.id).distinct(),history=(prior.history+"${timestamp(at)} 关联后续通知，截止时间未自动更改").takeLast(80)))
    }
    val item=Todo(title=f.titleForTask(),due=f.deadline,priority=if(f.important)2 else 1,tags=listOf(f.topic.label),sources=listOf(n.id),
        courseId=courseFor(f.course)?.id.orEmpty(),created=at,auto=auto)
    return todo(item).count(today(at)){copy(tasks=tasks+if(auto)1 else 0)}
}
fun Data.ingest(raw:String,source:String,published:Long=now(),link:String="",received:Long=now(),manual:Boolean=true,excerpt:Boolean=false,dateOnly:Boolean=false,historical:Boolean=false):Data {
    require(raw.length in 1..30000 && raw.isNotBlank()){"请提供一到三万字的正文"}
    val text=cleanText(raw)
    require(text.isNotBlank()){"内容为空"}
    val key=noticeKey(text,published)
    val stamp=today(received)
    val origin=Origin(source.trim().take(130).ifEmpty{"手动导入"},published,link.take(1500),raw,dateOnly,excerpt)
    val sameArticle=if(!dateOnly || !excerpt || link.isBlank())null else messages.firstOrNull { n->
        n.origins.any { o->o.dateOnly && o.excerpt && o.link==link &&
            o.body.substringBefore("\n$WEB_QUOTE\n")==raw.substringBefore("\n$WEB_QUOTE\n") }
    }
    val old=sameArticle ?: messages.firstOrNull{ it.key==key && kotlin.math.abs(it.at-published)<=30*DAY }
    val state=count(stamp){copy(received=this.received+1)}
    if(old!=null) {
        val merge=if(old.origins.any { it.name==origin.name&&it.link==origin.link&&it.body==raw })old else
            old.copy(origins=(old.origins+origin).take(12))
        return state.notice(merge).count(stamp){copy(merged=merged+1)}
    }
    val facts=analyze(raw,published,source)
    val previous=if(excerpt || historical)Previous()else linkCorrection(text,facts,published,origin.name)
    val f=when {
        excerpt->facts.copy(review=true,reason=facts.reason+when{
            origin.quotedWeb()->"；网页摘录，请核对原文和附件"
            origin.name=="掌上吾理"->"；系统通知，请核对掌上吾理中的最新安排"
            else->"；只有标题，请核对完整原文"
        })
        previous.ambiguous->facts.copy(review=true,reason=facts.reason+"；有相似任务，无法唯一关联，请核对课程与来源")
        else->facts
    }
    if(!manual && !f.important && capture.blockedWords.any{it.isNotBlank() && text.contains(it,true)}){
        return state.count(stamp){copy(rejected=rejected+1)}
    }
    val earlier=previous.notice
    val notice=Notice(text=raw,origins=listOf(origin),at=published,key=key,info=f,received=received,linkedId=earlier?.id.orEmpty(),
        read=historical,archived=historical,analysisPending=ai.autoAnalyze && !historical && !excerpt && (f.review||text.length>240) && !risky(text))
    val result=state.copy(messages=listOf(notice)+messages)
    if(excerpt||historical)return result
    if(earlier!=null && todos.any{earlier.id in it.sources} && !risky(text))return result.convert(notice,false,received)
    val safe=capture.automaticTodo && !f.review && f.action && f.confidence>=85 && f.related!=false &&
        f.deadline>received && f.correction.isEmpty() && f.change.isEmpty() && f.topic!=Topic.EXAM && !risky(text)
    return if(safe)result.convert(notice,true,received)else result
}
