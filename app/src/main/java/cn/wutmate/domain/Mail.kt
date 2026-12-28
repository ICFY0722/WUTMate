package cn.wutmate.domain

import kotlinx.serialization.Serializable
import java.io.*
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.Locale

const val MAIL_ID="mail:wut"
const val MAIL_HOST="imaphz.qiye.163.com"
private val addressPattern=Regex("""[A-Za-z0-9._+-]{1,80}@[A-Za-z0-9.-]{1,125}\.[A-Za-z]{2,20}""")
fun Data.mailFeed()=feeds.firstOrNull{it.id==MAIL_ID}?:Feed(MAIL_ID,"校园邮箱","mail")
@Serializable data class MailAccess(val account:String,val senders:List<String>,val secret:String) {
    fun validate() {
        require(account.matches(addressPattern)&&account.endsWith("@whut.edu.cn",true)){"请填写完整的学校邮箱地址"}
        require(senders.size in 1..8 && senders.all {it.matches(addressPattern)}){"请填写一到八个完整的允许发件邮箱"}
        require(secret.length in 1..256 && secret.all{it.code in 32..126}){"请输入有效的客户端授权码或专用密码"}
    }
    override fun toString()="校园邮箱配置（已隐藏）"
}
private val encoded=Regex("""=\?([A-Za-z0-9_-]{1,30})\?([bBqQ])\?([^?\s]{1,2000})\?=""")
private fun decodeHeader(value:String):String {
    val joined=value.replace(Regex("""(?<=\?=)\s+(?==\?)"""),"")
    return encoded.replace(joined) { item->
        val payload=item.groupValues[3]
        val type=item.groupValues[1].uppercase(Locale.ROOT)
        require(type in setOf("UTF-8","GBK","GB2312","GB18030","US-ASCII","ISO-8859-1","BIG5"))
        val bytes=if(item.groupValues[2].equals("b",true)) Base64.getDecoder().decode(payload)
        else {
            val buffer=ByteArrayOutputStream()
            var i=0
            while(i<payload.length) {
                when(val ch=payload[i++]){
                    '_'->buffer.write(32)
                    '='->{buffer.write(payload.substring(i,i+2).toInt(16));i+=2}
                    else->buffer.write(ch.code)
                }
            }
            buffer.toByteArray()
        }
        String(bytes,charset(type))
    }
}
fun mailItem(raw:String,allowed:Set<String>,uid:String,at:Long):Incoming? = runCatching {
    val fields=raw.substringBefore("\r\n\r\n").replace(Regex("""\r?\n[ \t]+""")," ").lines()
    fun field(key:String)=fields.single {it.substringBefore(':').equals(key,true)}.substringAfter(':').trim()
    val from=field("From")
    val name=if('<' in from)Regex("""^[^<>]*<([^<>]+)>$""").matchEntire(from)?.groupValues?.get(1)?:return null else from
    val sender=name.trim().lowercase(Locale.ROOT)
    if(sender !in allowed || !sender.matches(addressPattern))return null
    val subject=cleanText(decodeHeader(field("Subject")))
    if(subject.isEmpty()||subject.length>800||subject.anyOf("验证码","口令","授权码","password","登录确认","安全码","动态码","verification code","=?")||subject.any{it.isISOControl()})return null
    val dateValue=field("Date").substringBefore(" (").trim().replace(Regex("""\s+""")," ")
    val published=ZonedDateTime.parse(dateValue,DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
    if(published !in at-32*DAY..at)return null
    Incoming(subject,"校园邮箱 · $sender",published,"https://mail.whut.edu.cn/","$sender|$uid")
}.getOrNull()

/** Bounded read-only IMAP subset. Only called over verified TLS. No client-side scan fallback. */
class MailReader(stream:InputStream,private val out:OutputStream) {
    private val input=stream.buffered()
    private var serial=0
    private var remaining=900_000
    private fun next():Int {
        if(--remaining<0)throw IOException()
        return input.read().also { if(it<0)throw EOFException() }
    }
    private fun line():String {
        val s=StringBuilder()
        while(s.length<32768){
            val ch=next()
            if(ch==10)return s.toString().removeSuffix("\r")
            s.append(ch.toChar())
        }
        throw IOException()
    }
    private fun command(body:String,failure:String,accept:(String,ByteArray?)->Unit={_,_->}){
        val tag="M"+(++serial)
        require('\r' !in body&& '\n' !in body)
        out.write("$tag $body\r\n".toByteArray(Charsets.US_ASCII));out.flush()
        repeat(300){
            val row=line()
            if(row.startsWith("$tag ")){
                require(row.substringAfter(' ').substringBefore(' ').equals("OK",true)){failure}
                return
            }
            if(row.startsWith("* BYE",true))throw IOException()
            val literal=Regex("""\{(\d{1,9})\}$""").find(row)?.groupValues?.get(1)?.toInt()
            val value=if(literal!=null){
                if(literal>16384)throw IOException()
                ByteArray(literal){next().toByte()}
            }else null
            accept(row,value)
        }
        throw IOException()
    }
    private fun quote(s:String)="\""+s.replace("\\","\\\\").replace("\"","\\\"")+"\""
    fun read(config:MailAccess,at:Long,checkActive:()->Unit={}):List<Incoming> {
        config.validate()
        require(line().startsWith("* OK",true)){"邮箱服务暂不可用"}
        checkActive()
        command("LOGIN "+quote(config.account)+" "+quote(config.secret),"认证失败，请检查授权码及客户端访问设置")
        checkActive()
        command("EXAMINE INBOX","邮箱未允许只读访问，请检查客户端授权")
        val start=date(today(at)-30).format(DateTimeFormatter.ofPattern("dd-MMM-yyyy",Locale.ENGLISH))
        val ids=sortedSetOf<Long>()
        for(sender in config.senders){
            checkActive()
            command("UID SEARCH SINCE $start FROM "+quote(sender),"服务器不支持按发件人检索") { row,_->
                if(row.startsWith("* SEARCH ",true))row.substring(9).split(' ').mapNotNull{it.toLongOrNull()}.filter{it in 1..4294967295L}.forEach{ids+=it}
            }
        }
        val allowed=config.senders.map{it.lowercase(Locale.ROOT)}.toSet()
        val chosen=ids.toList().takeLast(20)
        val result=mutableListOf<Incoming>()
        if(chosen.isNotEmpty()){
            checkActive()
            command("UID FETCH "+chosen.joinToString(",")+" (UID BODY.PEEK[HEADER.FIELDS (FROM SUBJECT DATE)])","无法读取邮件标题") { row,value->
                if(value!=null && row.contains("FETCH",true) && row.contains("HEADER.FIELDS",true)){
                    val uid=Regex("""\bUID (\d+)""",RegexOption.IGNORE_CASE).find(row)?.groupValues?.get(1)
                    val item=mailItem(value.toString(Charsets.UTF_8),allowed,uid.orEmpty(),at)
                    if(item!=null)result+=item
                }
            }
        }
        checkActive()
        out.write("MEND LOGOUT\r\n".toByteArray(Charsets.US_ASCII));out.flush()
        return result
    }
}
