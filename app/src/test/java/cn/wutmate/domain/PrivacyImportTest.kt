package cn.wutmate.domain

import org.junit.Assert.*
import org.junit.Test

class PrivacyImportTest {
    private val term=Term(parseDay("2026-09-07")!!)
    private val t=time(term.monday,500)
    private val src=Sender("com.tencent.mm","微信",true,"测试班")
    private val base=Data(capture=Capture(listener=true,observeFrom=t)).feed(Feed("app:com.tencent.mm","微信",enabled=true))

    @Test fun privateChatNeverRead(){
        assertEquals(Access.DROP,base.access(src.copy(isGroup=false),t))
        assertEquals(Access.DROP,base.access(src.copy(group=""),t))
        val result=base.capture(src.copy(isGroup=false),"作业请于明天20:00前提交",t,t)
        assertTrue(result.messages.isEmpty());assertTrue(result.observations.isEmpty())
    }
    @Test fun unknownOnlyMetadata(){
        val x=src.copy(pkg="unknown.app",group="匿名组")
        val d=base.capture(x,"图书馆明天考试请立即参加",t,t)
        assertTrue(d.messages.isEmpty())
        assertEquals(0,d.observations.single().important)
        assertEquals(Access.DROP,base.access(x,t+7*DAY))
        assertEquals(Access.METADATA,base.access(x,t+7*DAY-1))
    }
    @Test fun groupRulesAndExclusions(){
        val restricted=base.copy(capture=base.capture.copy(onlyGroups=true,groups=listOf("第二群")))
        assertEquals(Access.METADATA,restricted.access(src,t))
        val d=base.capture(src,"高数考试通知",t,t)
        assertEquals(1,d.observations.single().important);assertEquals(1,d.messages.size)
        assertEquals(Access.DROP,d.copy(capture=d.capture.copy(blockedApps=listOf(src.pkg))).access(src,t))
        assertEquals(Access.DROP,d.copy(capture=d.capture.copy(blockedGroups=listOf(src.group))).access(src,t))
        assertTrue(base.capture(src,"验证码 321321",t,t).messages.isEmpty())
    }
    @Test fun importTable(){
        val input="课程名称\t星期\t周次\t节次\t教师\t教室\n测试课程\t周三\t1-16单周\t1-2\t测试教师\t测试室"
        val row=TimetableImport.parse(input,term).single()
        val c=row.candidate(term)!!
        assertTrue(row.accepted);assertEquals("测试课程",c.name);assertEquals("测试室",c.place)
        assertEquals(3,c.weekday);assertEquals((1..16 step 2).toList(),c.weeks)
        assertEquals(1,c.fromSlot);assertEquals(2,c.toSlot)
    }
    @Test fun importUnknownAndScreenshotNeedReview(){
        val uncertain=TimetableImport.parse("无法确定的几行文字",term).single()
        assertNull(uncertain.candidate(term));assertFalse(uncertain.accepted)
        val candidate=TimetableImport.parse("大学物理 周二 1-16周 08:00-09:40 鉴一201",term).single()
        assertFalse(candidate.accepted)
        assertEquals("大学物理",candidate.candidate(term)?.name)
        assertNull(candidate.candidate(Term()))
    }
    @Test fun importCsvWithCommasAndFixedDate(){
        val c=TimetableImport.parse("课程名,星期,周次,开始,结束\n测试,周三,\"1,3,5\",08:00,09:40",term).single().candidate(term)!!
        assertEquals(listOf(1,3,5),c.weeks)
        val exam=TimetableImport.parse("考试科目,日期,开始时间,结束时间\n考试甲,2026-09-30,09:00,10:00",term).single().candidate(term)!!
        assertTrue(exam.exam);assertEquals(parseDay("2026-09-30"),exam.onDay)
    }
}
