package cn.wutmate.domain

import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class AcademicCalendarTest {
    private val day=parseDay("2026-09-07")!!
    private val a=Course(id="jw_a",name="实验",onDay=day,place="南楼")
    private val b=Course(id="jw_b",name="实验",onDay=day+80,exam=true,place="一楼")
    private val moved=a.copy(id="jw_c",onDay=day+2,start=600,end=690,place="北楼")
    private val seat=b.copy(id="jw_d",onDay=b.onDay+1,place="二楼",memo="座位 3")
    private val first=AcademicSnapshot(owner="test",term="2026-2027-1",auto=true,attempt=10,
        lessons=listOf(a),exams=listOf(b),lessonTime=10,examTime=10)
    private fun initial()=first.mergeCalendar(AcademicSnapshot(),Data())
    private fun AcademicSnapshot.next()=copy(attempt=20,lessonTime=20,examTime=20,
        lessons=listOf(moved),exams=listOf(seat))

    @Test fun upgradeAndNetworkRecoveryHaveBoundedDelays(){
        val at=100*MINUTE
        assertEquals(0L,first.nextCheckDelay(at))
        val good=first.copy(lastCalendarCheck=at,examTime=at,lessonTime=at)
        assertEquals(180*MINUTE,good.nextCheckDelay(at,true))
        val partial=good.copy(examTime=0)
        assertEquals(30*MINUTE,partial.nextCheckDelay(at))
        assertEquals(5*MINUTE,partial.nextCheckDelay(at,true))
        assertEquals(0L,partial.nextCheckDelay(at+6*MINUTE,true))
    }

    @Test fun loginAndRestartAreIdempotent(){
        val v=initial()
        assertEquals(listOf(a,b),v.data.courses)
        val reopened=Json.decodeFromString(AcademicSnapshot.serializer(),Json.encodeToString(AcademicSnapshot.serializer(),v.state))
        val same=reopened.copy(attempt=30,lessonTime=30,examTime=30).mergeCalendar(reopened,v.data)
        assertSame(v.data,same.data)
        assertEquals(2,same.state.links.size)
        assertEquals(30L,same.state.calendarAt)
        assertTrue(same.data.undo(v.data.revisions.single()).courses.isEmpty())
    }

    @Test fun rescheduleKeepsLocalIdsAndCanBeUndoneWithoutImmediateReplay(){
        val (old,d)=initial().let{it.state to it.data}
        val change=old.next().mergeCalendar(old,d)
        assertEquals(listOf(moved.copy(id=a.id),seat.copy(id=b.id)),change.data.courses)
        assertTrue(change.state.additions(change.data,true).isEmpty())
        val restored=change.data.undo(change.data.revisions.first())
        assertEquals(d.courses,restored.courses)
        assertSame(restored,change.state.next().mergeCalendar(change.state,restored).data)
        val third=change.state.next().copy(lessons=listOf(a)).mergeCalendar(change.state,change.data)
        assertEquals(a,third.data.courses.single{!it.exam})
        assertEquals(2,third.data.courses.size)
    }

    @Test fun oldOneTapImportsAreAdoptedButDeletedRowsStayDeleted(){
        val old=first.copy(auto=false)
        val d=Data().importBoth(old.planImport(Data()))
        val v=first.next().mergeCalendar(old,d)
        assertEquals(2,v.data.courses.size)
        assertEquals("北楼",v.data.courses.first{!it.exam}.place)
        val removed=d.undo(d.revisions.single())
        assertSame(removed,first.mergeCalendar(old,removed).data)
        assertSame(removed,first.next().mergeCalendar(old,removed).data)
    }

    @Test fun partialFailureOnlyChangesSuccessfulSection(){
        val v=initial()
        val examOnly=v.state.next().copy(lessonTime=10).mergeCalendar(v.state,v.data)
        assertEquals(listOf(a,seat.copy(id=b.id)),examOnly.data.courses)
        val incomplete=v.state.next().copy(partialLessons=true).mergeCalendar(v.state,v.data)
        assertTrue(a in incomplete.data.courses)
        val missing=v.state.next().copy(lessons=emptyList()).mergeCalendar(v.state,v.data)
        assertTrue(a in missing.data.courses)
        assertTrue(a.id in missing.state.reviewLocal)
    }

    @Test fun pausedExpiredStaleAndSwitchedAccountsCannotSilentlyWrite(){
        val d=Data()
        for(s in listOf(first.copy(auto=false),first.copy(expired=true),first.copy(attempt=11),first.copy(owner=""))){
            assertSame(d,s.mergeCalendar(AcademicSnapshot(),d).data)
        }
        assertEquals(2,first.copy(auto=false).mergeCalendar(AcademicSnapshot(),d,explicit=true).data.courses.size)
        assertThrows(IllegalArgumentException::class.java){first.mergeCalendar(first.copy(owner="other"),d)}
        val v=initial()
        val next=v.state.next().copy(term="2026-2027-2").mergeCalendar(v.state,v.data)
        assertEquals(4,next.data.courses.size)
    }

    @Test fun manualChangesAndConflictsHavePriority(){
        val v=initial()
        val mine=a.copy(place="个人备注")
        val extra=seat.copy(id="mine",name="约会",exam=false)
        val d=v.data.revise("手动",listOf(a),listOf(mine,extra))
        val result=v.state.next().mergeCalendar(v.state,d)
        assertSame(d,result.data)
        assertEquals(setOf(a.id,b.id),result.state.reviewLocal.toSet())
        assertTrue(result.state.additions(d,false).isEmpty())
        val free=d.revise("移除冲突",listOf(extra),emptyList())
        val retry=result.state.next().mergeCalendar(result.state,free)
        assertTrue(mine in retry.data.courses)
        assertTrue(seat.copy(id=b.id) in retry.data.courses)
    }

    @Test fun multipleWeeksAndNewSessionsAreMatchedWithoutOrderDependence(){
        val week=a.copy(id="jw_week",onDay=day+7)
        val v=first.copy(lessons=listOf(a,week)).mergeCalendar(AcademicSnapshot(),Data())
        val extra=week.copy(id="jw_more",onDay=day+21)
        val r=v.state.next().copy(lessons=listOf(extra,week.copy(id="jw_room",place="新楼"),moved))
            .mergeCalendar(v.state,v.data)
        assertEquals(4,r.data.courses.size)
        assertEquals("新楼",r.data.courses.single{it.id==week.id}.place)
        assertEquals("北楼",r.data.courses.single{it.id==a.id}.place)
        assertTrue(extra in r.data.courses)
    }

    @Test fun ambiguousRescheduleIsHeldButOverlappingSchoolEventsAreVisible(){
        val week=a.copy(id="jw_week",onDay=day+7)
        val v=first.copy(lessons=listOf(a,week)).mergeCalendar(AcademicSnapshot(),Data())
        val later=listOf(week.copy(id="jw_e",onDay=day+21),week.copy(id="jw_f",onDay=day+28))
        val r=v.state.next().copy(lessons=later,exams=listOf(b)).mergeCalendar(v.state,v.data)
        assertSame(v.data,r.data)
        assertEquals(2,r.state.reviewLocal.size)
        val both=first.copy(exams=listOf(b.copy(onDay=a.onDay))).mergeCalendar(AcademicSnapshot(),Data())
        assertEquals(2,both.data.courses.size)
        assertTrue("时间重叠" in both.message)
    }

    @Test fun distinctCourseCodesPreventUnrelatedReplacement(){
        val v=first.copy(codes=mapOf(a.id to "one")).mergeCalendar(AcademicSnapshot(),Data())
        val next=v.state.next().copy(codes=mapOf(moved.id to "two")).mergeCalendar(v.state,v.data)
        assertTrue(a in next.data.courses)
        assertTrue(moved in next.data.courses)
        assertEquals(listOf(a.id),next.state.reviewLocal)
    }
}
