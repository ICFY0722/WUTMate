package cn.wutmate.domain

import org.junit.Test
import org.junit.Assert.*
import java.io.ByteArrayOutputStream

class BackupTest{
    private val at=time(parseDay("2026-12-24")!!,600)
    private val pass=newId()+"私密"
    private val recording=Course(name="高等数学",onDay=today(at)+1,start=480,end=540,rule=AlertRule(tone="content://ringtones/private"))
    private val draft=Todo(title="待办记录仅限测试",created=at,files=listOf(Attachment("content://files/private","个人文件")))
    private val state=Data(courses=listOf(recording),todos=listOf(draft),options=Options(lock=true),
        feeds=listOf(Feed("mail","私有邮箱","mail",true)),capture=Capture(listener=true,groups=listOf("群聊仅限本机")),
        ai=Intelligence(active="phone-model",mode=Mode.REMOTE,granted=setOf(Operation.CHAT),api=Api(url="https://account.example.org/v1")),
        stats=listOf(Stats(today(at),cost=9.1))).ingest("考试安排请核对原文","班级",at,received=at)
    private fun seal():ByteArray {
        val out=ByteArrayOutputStream()
        val p=pass.toCharArray()
        Backups.write(state,p,out)
        assertTrue(p.all{it=='\u0000'})
        return out.toByteArray()
    }
    @Test fun authenticatedRoundTrip(){
        val first=seal()
        assertFalse(first.contentEquals(seal()))
        assertFalse(first.toString(Charsets.UTF_8).contains(draft.title))
        val snap=Backups.read(first.inputStream(),pass.toCharArray())
        val json=codec.encodeToString(Snapshot.serializer(),snap)
        for(secret in listOf("content://","个人文件","私有邮箱","群聊仅限本机","phone-model","account.example.org"))assertFalse(json.contains(secret))
        val other=state.copy(ai=state.ai.copy(active="own"),options=Options(lock=true,hideContent=true)).count(today(at)){copy(cost=42.0)}
        val restored=snap.restoreOn(other)
        assertEquals(state.profile,restored.profile)
        assertEquals(state.messages.first().text,restored.messages.first().text)
        assertEquals(recording.name,restored.courses.first().name)
        assertTrue(restored.todos.first().files.isEmpty())
        assertEquals(Mode.LOCAL,restored.ai.mode)
        assertEquals("own",restored.ai.active)
        assertEquals(42.0,restored.stat(today(at)).cost,0.0)
        assertTrue(restored.options.lock && restored.options.hideContent)
        assertFalse(restored.capture.listener)
        assertFalse(restored.feeds.any{it.enabled})
    }
    @Test fun rejectsWrongPasswordTamperAndTruncation(){
        val first=seal()
        assertThrows(IllegalArgumentException::class.java){Backups.read(first.inputStream(),newId().toCharArray())}
        first[first.lastIndex]=(first.last().toInt() xor 1).toByte()
        assertThrows(IllegalArgumentException::class.java){Backups.read(first.inputStream(),pass.toCharArray())}
        assertThrows(IllegalArgumentException::class.java){Backups.read(first.take(10).toByteArray().inputStream(),pass.toCharArray())}
        assertThrows(IllegalArgumentException::class.java){Backups.write(state,"short".toCharArray(),ByteArrayOutputStream())}
    }
    @Test fun rejectsUnsafeStructures(){
        val snap=state.snapshot()
        for(s in listOf(snap.copy(version=2),snap.copy(courses=snap.courses+snap.courses),snap.copy(todos=listOf(draft)),snap.copy(term=Term(slots=emptyList())),
            snap.copy(todos=listOf(draft.copy(priority=9,files=emptyList()))),snap.copy(courses=listOf(recording.copy(start=-1))))) {
            assertThrows(IllegalArgumentException::class.java){s.restoreOn(Data())}
        }
    }
    @Test fun icsHasCorrectUtcEscapingAndLineFolding(){
        val title="实验,分组;明细\nBEGIN:VALARM"+"测试".repeat(22)
        val calendar=state.copy(courses=listOf(recording.copy(name=title))).calendar(at)
        assertTrue(calendar.contains("DTSTART:20261225T000000Z"))
        assertTrue(calendar.contains("DTEND:20261225T010000Z"))
        assertFalse(calendar.contains("\r\nBEGIN:VALARM"))
        assertTrue(calendar.contains("实验\\,分组\\;明细\\nBEGIN"))
        assertTrue(calendar.split("\r\n").all{it.toByteArray().size<=75})
        assertFalse(calendar.contains(draft.title))
        assertFalse(calendar.contains("content://"))
    }
}
