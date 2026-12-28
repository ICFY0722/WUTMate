package cn.wutmate.domain

import org.junit.Test
import org.junit.Assert.*
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.Base64
import java.util.Locale

class MailTest {
    private val at=time(parseDay("2026-12-24")!!,480)
    private val sender="dept@example.org"
    private val config=MailAccess("student@whut.edu.cn",listOf(sender),newId())
    private val subject=Base64.getEncoder().encodeToString("课程分组公示".toByteArray())
    private val header="From: Department <$sender>\r\nSubject: =?UTF-8?B?$subject?=\r\nDate: Tue, 22 Dec 2026 10:02:39 +0800\r\n\r\n"
    @Test fun ignoresSpoofedOrSensitiveMessages(){
        fun parse(s:String)=mailItem(s,setOf(sender),"12",at)
        assertEquals("课程分组公示",parse(header)?.content)
        assertEquals("abc def",parse(header.replace("B?$subject","Q?abc_def"))?.content)
        assertNull(parse(header.replace(sender,"dept@example.org.evil")))
        assertNull(parse(header.replace(sender,"someone@example.org")))
        assertNull(parse(header.replace("Department","$sender <x@y.org>")))
        assertNull(parse(header.replace("Subject:","Subject: 验证码 ")))
        assertNull(parse(header.replace("2026","2027")))
        assertNull(parse(header.replace("Date:","Delivered:")))
        assertNull(parse(header.replace("From:","From: dept@example.org\r\nFrom:")))
    }
    @Test fun scopedReadOnlyConversation(){
        val response="* OK server ready\r\nM1 OK auth\r\n* 56 EXISTS\r\nM2 OK [READ-ONLY] selected\r\n"+
            "* SEARCH 12\r\nM3 OK search\r\n* 1 FETCH (UID 12 BODY[HEADER.FIELDS (FROM SUBJECT DATE)] {${header.toByteArray().size}}\r\n"+
            header+")\r\nM4 OK fetch\r\n"
        val out=ByteArrayOutputStream()
        val rows=MailReader(response.byteInputStream(),out).read(config,at)
        assertEquals("课程分组公示",rows.single().content)
        val req=out.toString("US-ASCII")
        assertTrue("EXAMINE INBOX" in req)
        assertTrue("UID SEARCH SINCE 24-Nov-2026 FROM \"$sender\"" in req)
        assertTrue("UID FETCH 12 (UID BODY.PEEK[HEADER.FIELDS (FROM SUBJECT DATE)])" in req)
        assertFalse(req.uppercase(Locale.ROOT).anyOf(" DELETE "," STORE "," EXPUNGE "," SELECT "," BODY[]"," SEND "))
    }
    @Test fun noCredentialOrCommandLeak(){
        assertFalse(config.toString().contains(config.secret))
        for(c in listOf(config.copy(senders=emptyList()),config.copy(secret="x\r\nX LOGOUT"),config.copy(account="a@foreign.org"),config.copy(senders=listOf("abc"))))
            assertThrows(IllegalArgumentException::class.java){ c.validate() }
        val error=assertThrows(IllegalArgumentException::class.java) {
            MailReader(("* OK\r\nM1 NO "+config.secret+"\r\n").byteInputStream(),ByteArrayOutputStream()).read(config,at)
        }
        assertFalse(error.message.orEmpty().contains(config.secret))
        assertThrows(IOException::class.java){
            MailReader("* OK\r\n* FETCH {999999}\r\n".byteInputStream(),ByteArrayOutputStream()).read(config,at)
        }
    }
}
