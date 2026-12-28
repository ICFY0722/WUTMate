package cn.wutmate.domain

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.URI
import java.security.SecureRandom
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

private fun AlertRule.portable()=copy(tone="",toneLabel="系统默认")
private fun Course.portable()=copy(rule=rule?.portable())
private fun Todo.portable()=copy(rule=rule?.portable(),files=emptyList())
private fun Reminders.portable()=copy(defaults=defaults.mapValues{it.value.portable()},topics=topics.mapValues{it.value.portable()})
private fun Revision.portable()=copy(before=before.map { it.portable() },after=after.map { it.portable() })
private fun Notice.portable()=copy(rule=rule?.portable(),analysisPending=false,attempts=0)

/** An allow-list, not a copy of the application settings. Even new device fields stay local by default. */
@Serializable
data class Snapshot(
    val version:Int,val exportedAt:Long,val profile:Profile,val term:Term,
    val courses:List<Course>,val todos:List<Todo>,val messages:List<Notice>,val revisions:List<Revision>,
    val reminders:Reminders,val memories:List<Memory>,val labels:List<Label>,val chat:List<Turn>
) {
    private fun validateIds(list:List<String>) {
        require(list.all{it.matches(Regex("""[a-zA-Z0-9_-]{1,128}"""))} && list.size==list.distinct().size)
    }
    private fun validateRule(rule:AlertRule?) { require(rule==null || rule.ok()&&rule.tone.isEmpty()) }
    fun validate() {
        require(version==1 && exportedAt in 1..4_133_980_800_000L && term.ok())
        require(profile.nickname.length in 1..200 && profile.interests.size<=500 && term.holidays.size<=5000)
        require(courses.size<=4000 && todos.size<=30000 && messages.size<=30000 && chat.size<=100 && revisions.size<=200)
        validateIds(courses.map{it.id}+todos.map{it.id}+messages.map{it.id})
        validateIds(memories.map{it.id});validateIds(revisions.map{it.id});validateIds(chat.map{it.id});validateIds(labels.map{it.id})
        val max=4_133_980_800_000L
        for(c in courses){
            require(c.valid(term) && c.cancelled.all{it in 1..48000L} && c.weeks.size<=52)
            validateRule(c.rule)
        }
        for(r in revisions) {
            require(r.at in 1..max && r.oldTerm?.ok()!=false && r.newTerm?.ok()!=false)
            validateIds(r.before.map{it.id});validateIds(r.after.map{it.id})
            for(c in r.before+r.after){
                require(c.name.length in 1..200 && c.color in 0..15 && c.start in 0..1438 && c.end in c.start+1..1439)
                validateRule(c.rule)
            }
        }
        for(t in todos){
            require(t.title.length in 1..200 && t.priority in 0..2 && t.created in 1..max && t.due in 0..max && t.finished in 0..max)
            require(t.completions.all{it in 1..max}&&t.previousDue.all{it in 1..max}&&t.files.isEmpty())
            require(t.repeat==Repeat.NONE || t.due>0)
            require(t.cycles.size<=minOf(500,t.previousDue.size,t.completions.size))
            for(cycle in t.cycles){
                require(cycle.nextDue in 1..max && cycle.monthDay in 0..31)
                require(cycle.stepLabels.isEmpty() || cycle.stepLabels.matches(Regex("[0-9a-f]{64}")))
                require(cycle.checked.all{it>=0} && cycle.checked.zipWithNext().all{(a,b)->a<b})
            }
            validateRule(t.rule)
        }
        for(n in messages){
            require(n.text.length in 1..30000 && n.at in 1..max && n.received in 1..max && n.origins.size in 1..12)
            require(n.info.deadline in 0..max && n.info.confidence in 0..100 && n.info.urgency in 0..3)
            require(!n.analysisPending && n.reviewedAt in 0..max)
            validateRule(n.rule)
            for(o in n.origins){
                require(o.body.length<=30000 && o.at in 1..max && o.name.length<=130)
                if(o.link.isNotEmpty()){
                    val u=URI(o.link)
                    require((u.scheme=="https" || o.excerpt && o.dateOnly && campusHttpArticle(o.link)) &&
                        u.host!=null && u.userInfo==null && o.link.length<=1500)
                }
            }
        }
        require(chat.all{it.at in 1..max && it.text.length<=30000 && it.links.size<=100})
        require(reminders.gentle in setOf(Sound.QUIET,Sound.VIBRATE,Sound.OFF) && reminders.snooze in 1..1440)
        for(r in reminders.defaults.values+reminders.topics.values)validateRule(r)
        require(reminders.windows.all {w->w.start in 0..1439 && w.end in 0..1439 && w.days.all{it in 1..7}})
    }
    fun restoreOn(current:Data,preview:Data=current):Data {
        require(current.courses==preview.courses && current.messages==preview.messages && current.todos==preview.todos &&
            current.chat==preview.chat && current.memories==preview.memories && current.term==preview.term &&
            current.profile==preview.profile && current.reminders==preview.reminders && current.labels==preview.labels &&
            current.revisions==preview.revisions && current.observations==preview.observations &&
            current.alarm.snoozed==preview.alarm.snoozed && current.capture==preview.capture &&
            current.iwut==preview.iwut && current.feeds==preview.feeds && current.ai==preview.ai){"本机数据或授权已变化，请重新选择备份"}
        validate()
        // Device grants, alarm handles, local models and spend must never be cloned from another device.
        return current.copy(profile=profile,term=term,courses=courses,todos=todos,messages=messages,revisions=revisions,
            reminders=reminders,memories=memories,labels=labels,chat=chat,observations=emptyList(),alarm=AlarmBook(),
            iwut=IwutState(),capture=current.capture.copy(listener=false,observeFrom=0),feeds=current.feeds.map{it.copy(enabled=false)},
            ai=current.ai.copy(mode=Mode.LOCAL,granted=emptySet(),autoAnalyze=false))
    }
}
fun Data.snapshot(at:Long=now())=Snapshot(1,at,profile,term,courses.map{it.portable()},todos.map{it.portable()},
    messages.map{it.portable()},revisions.map{it.portable()},reminders.portable(),memories,labels,chat)

object Backups {
    private val json=Json{encodeDefaults=true;explicitNulls=false;ignoreUnknownKeys=false}
    private val header="WUTMATE1".toByteArray(Charsets.US_ASCII)
    private const val CAP=16*1024*1024
    private const val PREFIX=8+16+12
    private const val ITERATIONS=600_000
    private fun crypt(mode:Int,prefix:ByteArray,pass:CharArray):Cipher {
        require(pass.size in 8..200 && pass.any{!it.isWhitespace()}){"备份密码须为八到两百个字符"}
        val spec=PBEKeySpec(pass,prefix.copyOfRange(8,24),ITERATIONS,256)
        val key=try {SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded}
            finally {spec.clearPassword()}
        return try{
            Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(mode,SecretKeySpec(key,"AES"),GCMParameterSpec(128,prefix,24,12))
                updateAAD(prefix)
            }
        }finally{key.fill(0)}
    }
    fun write(data:Data,password:CharArray,out:OutputStream) {
        try {
            val value=data.snapshot()
            value.validate()
            val prefix=ByteArray(PREFIX).also{SecureRandom().nextBytes(it);header.copyInto(it)}
            val enc=crypt(Cipher.ENCRYPT_MODE,prefix,password)
            val bytes=json.encodeToString(Snapshot.serializer(),value).toByteArray()
            try{
                require(bytes.size<=CAP){"备份超过容量限制，请先清理历史"}
                val sealed=enc.doFinal(bytes)
                out.write(prefix);out.write(sealed);out.flush()
            }finally{bytes.fill(0)}
        }finally{password.fill('\u0000')}
    }
    fun read(input:InputStream,password:CharArray):Snapshot {
        try{
            val packet=ByteArrayOutputStream()
            val buf=ByteArray(16*1024)
            while(true){
                val n=input.read(buf)
                if(n<=0)break
                require(packet.size()+n<=CAP+PREFIX+16)
                packet.write(buf,0,n)
            }
            val data=packet.toByteArray()
            require(data.size>PREFIX+16 && data.copyOfRange(0,8).contentEquals(header))
            val dec=crypt(Cipher.DECRYPT_MODE,data.copyOfRange(0,PREFIX),password)
            val bytes=dec.doFinal(data,PREFIX,data.size-PREFIX)
            return try {json.decodeFromString(Snapshot.serializer(),bytes.toString(Charsets.UTF_8)).also{it.validate()}}
            finally {bytes.fill(0)}
        }catch(_:Exception){throw IllegalArgumentException("密码错误、备份损坏或版本不支持")}
        finally {password.fill('\u0000')}
    }
}

/** RFC 5545 UTC calendar. No reminders, message bodies, URI permissions or credentials. */
fun Data.calendar(at:Long=now()):String {
    val formatter=DateTimeFormatter.ofPattern("uuuuMMdd'T'HHmmss'Z'",Locale.ROOT).withZone(ZoneOffset.UTC)
    fun stamp(ms:Long)=formatter.format(Instant.ofEpochMilli(ms))
    fun plain(value:String)=value.replace("\\","\\\\").replace("\r\n","\n").replace("\r","\n")
        .replace("\n","\\n").replace(",","\\,").replace(";","\\;")
    val text=StringBuilder()
    fun line(raw:String){
        var len=0
        var pos=0
        while(pos<raw.length) {
            val cp=raw.codePointAt(pos)
            val width=when{cp<128->1;cp<2048->2;cp<65536->3;else->4}
            if(len+width>75){text.append("\r\n ");len=1}
            text.appendCodePoint(cp);pos+=Character.charCount(cp);len+=width
        }
        text.append("\r\n")
    }
    line("BEGIN:VCALENDAR");line("VERSION:2.0");line("PRODID:-//WUT Mate//Personal//ZH")
    for(c in courses)for(day in c.days(term)){
        line("BEGIN:VEVENT");line("UID:${c.id}-$day@wutmate.local")
        line("DTSTAMP:"+stamp(at))
        line("DTSTART:"+stamp(time(day,c.start)));line("DTEND:"+stamp(time(day,c.end)))
        line("SUMMARY:"+plain(if(c.exam)"考试 · "+c.name else c.name))
        if(c.where.isNotEmpty())line("LOCATION:"+plain(c.where))
        if(c.teacher.isNotBlank())line("DESCRIPTION:"+plain(c.teacher))
        line("END:VEVENT")
    }
    line("END:VCALENDAR")
    return text.toString()
}
