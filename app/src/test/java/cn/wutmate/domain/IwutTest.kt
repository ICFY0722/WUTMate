package cn.wutmate.domain

import org.junit.Assert.*
import org.junit.Test

class IwutTest {
    private val from=parseDay("2027-01-04")!!
    private val at=time(from,300)
    private fun row(day:Long=from,name:String="离散数学",start:Int=480,place:String="武理-南湖101")=
        requireNotNull(iwutCourse(name,place,"教师: 测试教师\n不保存其他备注",time(day,start),time(day,start+90),from))
    private fun state(vararg courses:Course)=IwutState(newId(),at,at,"",from,courses.toList())
    @Test fun ownerOnlyFieldsAndDates() {
        val a=row()
        assertEquals("南湖101",a.place)
        assertEquals("测试教师",a.teacher)
        assertEquals("",iwutTeacher("个人备注"))
        assertEquals("老师",iwutTeacher("Teacher: 老师"))
        assertEquals("教师名",iwutTeacher("教师：教师名"))
        assertEquals(from,a.onDay)
        assertEquals(a.id,row().id)
        assertNotEquals(a.id,row(from+1).id)
        assertNotEquals(a.id,row(place="教二楼").id)
        assertEquals(480,a.start)
        assertEquals(570,a.end)
        assertFalse(a.memo.contains("其他备注"))
        for(day in listOf(from-1,from+IWUT_SPAN)){
            assertNull(iwutCourse("课","","",time(day,30),time(day,140),from))
        }
        assertNull(iwutCourse("课","","",at,at+DAY,from))
        assertNull(iwutCourse("课","","",at+1,at+MINUTE,from))
        assertNull(iwutCourse(" ","","",at,at+MINUTE,from))
        assertNull(iwutCourse("课","","",at,at,from))
    }
    @Test fun noImplicitWritesNoConflictingSelectionAndUndo(){
        val a=row()
        val b=row(name="数据结构",start=495)
        val c=row(from+1)
        val s=Data(iwut=state(a,b,c))
        val change=s.iwutChanges()
        assertTrue(s.courses.isEmpty())
        assertEquals(setOf(a.id,b.id),change.collisions)
        assertEquals(setOf(c.id),change.best)
        val result=s.acceptIwut(s,change.best,emptySet())
        assertEquals(listOf(c),result.courses)
        assertEquals(1,result.iwutChanges().present)
        val undone=result.undo(result.revisions.first())
        assertTrue(undone.courses.isEmpty())
        assertEquals(3,undone.iwutChanges().size)
        val restored=result.snapshot(at).restoreOn(result)
        assertFalse(restored.iwut.enabled)
        assertTrue(restored.iwut.entries.isEmpty())
        assertEquals(result.courses,restored.courses)
    }
    @Test fun oldRevisionsAndManualChangesArePreserved(){
        val removed=row()
        val manual=row(from+2).copy(place="人手调整")
        val a=row(from+3)
        val s=Data(courses=listOf(removed,manual),iwut=state(a))
        assertEquals(listOf(removed),s.iwutChanges().missing)
        assertTrue(s.copy(iwut=state()).iwutChanges().missing.isEmpty())
        assertTrue(s.copy(iwut=state(a).copy(skipped=1)).iwutChanges().missing.isEmpty())
        assertTrue(s.copy(iwut=state(a).copy(failure="失败")).iwutChanges().missing.isEmpty())
        assertThrows(IllegalArgumentException::class.java){ s.acceptIwut(s,emptySet(),setOf(manual.id)) }
        assertThrows(IllegalArgumentException::class.java){ s.copy(iwut=state(a)).acceptIwut(s,setOf(a.id),emptySet()) }
        assertThrows(IllegalArgumentException::class.java){ s.copy(courses=emptyList()).acceptIwut(s,setOf(a.id),emptySet()) }
        val updated=s.acceptIwut(s,setOf(a.id),setOf(removed.id))
        assertEquals(setOf(a,manual),updated.courses.toSet())
        assertEquals(s.courses.toSet(),updated.undo(updated.revisions.first()).courses.toSet())
    }
    @Test fun localWeekClassIsMatchedWithoutDuplicate(){
        val x=row()
        val standard=x.copy(id=newId(),onDay=0,weeks=listOf(1,2),teacher="",place="")
        val s=Data(term=Term(monday=from),courses=listOf(standard),iwut=state(x,row(from+7)))
        assertEquals(0,s.iwutChanges().size)
        assertEquals(2,s.iwutChanges().present)
    }
    @Test fun calendarSourceNotRestoredAcrossGrants() {
        val a=state(row())
        assertFalse(IwutState().due(at))
        assertFalse(a.due(at+2*MINUTE))
        assertTrue(a.due(at+60*MINUTE))
        val first=Data(iwut=a)
        val restored=first.snapshot(at).restoreOn(first)
        assertEquals(IwutState(),restored.iwut)
        assertThrows(IllegalArgumentException::class.java){first.snapshot(at).restoreOn(restored,first)}
    }
    @Test fun onlyAcademicNotificationsAndGradeBodyNeverRead(){
        val titleOnly=iwutSummary("misc","有新成绩"){error("must not resolve grade details")}
        assertTrue(titleOnly!!.contains("新成绩"))
        assertNull(iwutSummary("other","日常聊天"){error("unrelated")})
        assertNull(iwutSummary("other","课表变动"){""})
        assertTrue(iwutSummary("exam_reminder","期末考试"){"12:00"}!!.contains("12:00"))
        val source=Sender(IWUT_PACKAGE,"掌上吾理",false,channelPost=true)
        val s=Data(capture=Capture(listener=true))
        assertEquals(Access.DROP,s.access(source,at))
        val active=s.feed(s.appFeed(IWUT_PACKAGE).copy(enabled=true))
        assertEquals(Access.READ,active.access(source,at))
        assertEquals(Access.DROP,active.access(source.copy(isGroup=true,group="测试"),at))
        assertEquals(Access.DROP,active.access(source.copy(channelPost=false),at))
        assertEquals(Access.DROP,active.copy(capture=s.capture.copy(onlyGroups=true)).access(source,at))
        val next=active.capture(source,"新的考试安排\n软件9901班明天晚上八点提交高数作业",at,at)
        assertTrue(next.messages.single().reviewPending)
        assertTrue(next.todos.isEmpty())
    }
}
