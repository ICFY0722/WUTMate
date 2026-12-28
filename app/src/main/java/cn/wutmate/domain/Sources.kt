package cn.wutmate.domain

val chatPackages = linkedMapOf(
    "com.tencent.mobileqq" to "QQ",
    "com.tencent.mm" to "微信",
    "com.tencent.wework" to "企业微信",
    "com.tencent.tim" to "TIM",
    "com.chaoxing.mobile" to "学习通",
    IWUT_PACKAGE to "掌上吾理"
)
fun Data.appFeed(pkg:String,title:String=chatPackages[pkg]?:pkg) = feeds.firstOrNull {it.id=="app:$pkg"}?:Feed("app:$pkg",title)
data class Sender(val pkg:String,val label:String,val isGroup:Boolean,val group:String="",val author:String="",val channelPost:Boolean=false)
enum class Access { DROP, METADATA, READ }

/** Author and conversation metadata must never override private-chat exclusion. */
fun Data.access(src:Sender,at:Long):Access {
    if(!capture.listener||src.pkg in capture.blockedApps)return Access.DROP
    val knownGroup=src.isGroup&&src.group.isNotBlank()
    val trustedPost=src.pkg in setOf("com.chaoxing.mobile",IWUT_PACKAGE) && src.channelPost
    if(src.pkg==IWUT_PACKAGE && (!trustedPost || src.isGroup))return Access.DROP
    if(!knownGroup&&!trustedPost)return Access.DROP
    if(src.group in capture.blockedGroups && src.group.isNotBlank())return Access.DROP
    val enabled=appFeed(src.pkg).enabled
    val chosen=!capture.onlyGroups || (knownGroup && src.group in capture.groups)
    return when {
        chosen && enabled -> Access.READ
        capture.observing(at)->Access.METADATA
        else->Access.DROP
    }
}
fun Data.observe(src:Sender,t:Long,raw:String?=null):Data {
    if(!capture.observing(t)||access(src,t)==Access.DROP)return this
    val group=if(src.isGroup)src.group else ""
    val id=stableHash(src.pkg+"|"+group)
    val old=observations.firstOrNull{it.id==id}?:Observation(id,src.pkg,src.label,group)
    val input=(group+" "+if(access(src,t)==Access.READ)raw.orEmpty()else "").take(5000)
    val f=analyze(input,t)
    val school=f.course.isNotEmpty() || f.related==true || f.topic !in setOf(Topic.REVIEW,Topic.OTHER) || input.anyOf("武理","理工","班","学生","学院","大学","课程")
    val updated=old.copy(count=old.count+1,last=t,campus=old.campus+if(school)1 else 0,
        important=old.important+if(f.important)1 else 0, course=old.course+if(f.course.isNotBlank())1 else 0,
        activeDays=old.activeDays+today(t))
    return copy(observations=(listOf(updated)+observations.filterNot {it.id==id}).take(400))
}
fun Observation.score()=important*5+course*3+campus*2+activeDays.size
fun Data.capture(src:Sender,body:String?,at:Long,received:Long=now()):Data {
    val policy=access(src,received)
    if(policy==Access.DROP)return this
    val s=observe(src,received,body)
    if(policy!=Access.READ)return s
    val feed=appFeed(src.pkg,src.label)
    if(body.isNullOrBlank()||body.anyOf("条新消息","你收到了一条消息","收到一条新消息","内容已隐藏","验证码","动态口令")||body.length>30000) {
        return s.feed(feed.copy(lastAttempt=received,failure="通知没有可用正文、内容受保护或过长")).count(today(received)){copy(rejected=rejected+1)}
    }
    val source=listOf(src.label,src.group,src.author.takeIf { it in capture.contacts }.orEmpty()).filter(String::isNotBlank).joinToString(" · ")
    return s.ingest(body,source,at,received=received,manual=false,excerpt=src.pkg==IWUT_PACKAGE).feed(feed.copy(lastOk=received,lastAttempt=received,failure=""))
}
data class Incoming(val content:String,val source:String,val at:Long,val link:String="",val tag:String="",val dateOnly:Boolean=false,val detail:String="")
interface CampusSource {
    val id:String
    val coverage:String
    suspend fun fetch(previous:Feed):List<Incoming>
}
