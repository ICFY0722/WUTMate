package cn.wutmate.domain

import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class AcademicCalendarTest {
    @Test fun healthyAccountCanCheckAgainOnWifiBeforePeriodicPoll(){
        val s=first.copy(lastCalendarCheck=10L)
        assertFalse(s.hasCalendarBacklog())
        assertTrue(s.nextCheckDelay(10L+6*MINUTE,arrival=true)>0)
        assertEquals(8000L,s.arrivalDelayMs(10L+6*MINUTE))
    }

    @Test fun reconnectBurstWaitsForTheRemainingCooldown(){
        val s=first.copy(lastCalendarCheck=10L)
        assertEquals(5*MINUTE+8000L,s.arrivalDelayMs(10L))
        assertEquals(MINUTE+8000L,s.arrivalDelayMs(10L+4*MINUTE))
        assertEquals(0L,s.arrivalCooldown(10L+5*MINUTE))
        assertEquals(8000L,s.arrivalDelayMs(9L))
        assertEquals(8000L,AcademicSnapshot().arrivalDelayMs(10L))
    }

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

    @Test fun reconcileMissingRowsDespiteLinksWithoutReplayingSchoolAlerts(){
        val v=initial()
        val lost=v.data.copy(courses=emptyList())
        assertTrue(v.state.needsCalendarRepair(lost))
        val repaired=v.state.mergeCalendar(v.state,lost)
        assertEquals(listOf(a,b),repaired.data.courses)
        assertTrue("自动补齐 1 个课次、1 场考试" in repaired.message)
        assertTrue("课次 1/1 · 考试 1/1" in repaired.message)
        assertTrue(repaired.state.recordChanges(v.state,repaired.data).changes.isEmpty())
        assertFalse(repaired.state.needsCalendarRepair(repaired.data))
        assertSame(repaired.data,repaired.state.mergeCalendar(repaired.state,repaired.data).data)
        assertEquals(2,repaired.data.revisions.size)
        val undo=repaired.data.undo(repaired.data.revisions.first())
        assertSame(undo,repaired.state.mergeCalendar(repaired.state,undo).data)
    }

    @Test fun gapsAfterMoveReuseLocalIdentityAndLatestOfficialSeat(){
        val v=initial()
        val movedOnce=v.state.next().mergeCalendar(v.state,v.data)
        val empty=movedOnce.data.copy(courses=emptyList(),revisions=emptyList())
        val retry=movedOnce.state.copy(attempt=30,lessonTime=30,examTime=30,
            exams=listOf(seat.copy(id="jw_latest",memo="座位 22")))
        val restored=retry.mergeCalendar(movedOnce.state,empty)
        assertEquals(setOf(a.id,b.id),restored.data.courses.map{it.id}.toSet())
        assertEquals("座位 22",restored.data.courses.single{it.exam}.memo)
        assertEquals("北楼",restored.data.courses.single{!it.exam}.place)
        assertTrue("自动补齐 1 个课次、1 场考试" in restored.message)
        assertSame(restored.data,restored.state.mergeCalendar(restored.state,restored.data).data)
    }

    @Test fun removalSurvivesHistoryPruningWhileUnrelatedLostExamReturns(){
        val v=initial()
        val d=v.data.revise("删除",listOf(a),emptyList()).copy(courses=emptyList())
        val repaired=v.state.mergeCalendar(v.state,d)
        assertEquals(listOf(b),repaired.data.courses)
        assertTrue("课次 0/1 · 考试 1/1" in repaired.message)
        val pruned=repaired.data.copy(revisions=emptyList())
        val reopened=Json.decodeFromString(AcademicSnapshot.serializer(),Json.encodeToString(AcademicSnapshot.serializer(),repaired.state))
        assertSame(pruned,reopened.mergeCalendar(reopened,pruned).data)
        assertFalse(reopened.needsCalendarRepair(pruned))
        assertEquals(2,reopened.mergeCalendar(reopened,pruned,explicit=true).data.courses.size)
    }

    @Test fun staleModuleCannotRefillFromCacheAndPartialSuccessIsCountedSeparately(){
        val v=initial()
        val empty=v.data.copy(courses=emptyList())
        val next=v.state.copy(attempt=20,examTime=20)
        val repair=next.mergeCalendar(v.state,empty)
        assertEquals(listOf(b),repair.data.courses)
        assertTrue("考试 1/1" in repair.message)
        assertFalse("课次 1/1" in repair.message)
        assertFalse(repair.state.needsCalendarRepair(repair.data))
        assertEquals(2,repair.state.copy(lessonTime=20).mergeCalendar(repair.state,repair.data).data.courses.size)
    }

    @Test fun matchingTimetableFromFileCountsOnceAndPersonalPlansCanCoexist(){
        val v=initial()
        val own=a.copy(id="file",onDay=0,weekday=1,weeks=listOf(1))
        val note=b.copy(id="mine",exam=false,name="还书")
        val d=Data(term=Term(monday=day),courses=listOf(own,note))
        val result=v.state.mergeCalendar(v.state,d)
        assertEquals(listOf(own,note,b),result.data.courses)
        assertTrue("课次 1/1 · 考试 1/1" in result.message)
        assertTrue("时间重叠" in result.message)
        assertFalse(result.state.needsCalendarRepair(result.data))
        assertSame(result.data,result.state.mergeCalendar(result.state,result.data).data)
    }

    @Test fun neverImportedRecordAndNewCourseAreDistinguished(){
        val extra=a.copy(id="jw_2",onDay=day+7)
        val d=Data(courses=listOf(a))
        val result=first.copy(lessons=listOf(a,extra)).mergeCalendar(first,d)
        assertEquals(3,result.data.courses.size)
        assertTrue("自动补齐 0 个课次、1 场考试" in result.message)
        assertTrue("新增 1 个课次、0 场考试" in result.message)
        val saved=result.state.copy(lastCalendarCheck=10)
        assertEquals(5*MINUTE,saved.nextCheckDelay(10,localGap=true))
        assertEquals(0L,saved.nextCheckDelay(10+6*MINUTE,localGap=true))
        assertFalse(saved.copy(auto=false).needsCalendarRepair(Data()))
        assertFalse(saved.copy(expired=true).needsCalendarRepair(Data()))
    }

    @Test fun retryEligibilitySurvivesRestartAndStopsOnPauseOrChallenge(){
        val good=first.copy(lastCalendarCheck=10)
        assertFalse(good.hasCalendarBacklog())
        for(s in listOf(good.copy(examTime=0),good.copy(lessonTime=0),good.copy(calendarWriteFailed=true),
            good.copy(unscheduled=listOf("待排")),good.copy(partialLessons=true),good.copy(retryRows=listOf("jw_x")),
            good.copy(waitingForNetwork=true))){
            val stored=Json.decodeFromString(AcademicSnapshot.serializer(),Json.encodeToString(AcademicSnapshot.serializer(),s))
            assertTrue(stored.retryAllowed())
            assertEquals(5*MINUTE,stored.nextCheckDelay(10,arrival=true))
            assertEquals(0L,stored.nextCheckDelay(10+5*MINUTE,arrival=true))
            assertFalse(stored.copy(auto=false).retryAllowed())
            assertFalse(stored.copy(owner="").retryAllowed())
            assertFalse(stored.copy(expired=true,issue="需要验证码").retryAllowed())
        }
        val deferred=good.copy(retryRound=MAX_CALENDAR_RETRIES,examTime=0)
        assertFalse(deferred.retryAllowed())
        assertEquals(0L,deferred.nextCheckDelay(10+5*MINUTE,arrival=true))
    }

    @Test fun firstSuccessfulReadAfterPartialFailureNotifiesOnlyCommittedRows(){
        val prior=first.copy(lastCalendarCheck=10,examTime=0,exams=emptyList())
        val initial=prior.mergeCalendar(AcademicSnapshot(),Data())
        val request=first.copy(lastCalendarCheck=20,attempt=20,examTime=20,lessonTime=20)
        val fixed=request.mergeCalendar(initial.state,initial.data)
        val report=fixed.state.recordChanges(initial.state,fixed.data).recordImportResult(initial.state)
        assertTrue("已补齐考试 · 实验" in report.changes.single().preview())
        assertEquals(1,report.changes.single().size)
        assertFalse(report.hasCalendarBacklog())
        val repeated=report.copy(attempt=30,examTime=30,lessonTime=30,lastCalendarCheck=30).mergeCalendar(report,fixed.data)
        assertSame(fixed.data,repeated.data)
        assertEquals(report.changes,repeated.state.recordChanges(report,repeated.data).recordImportResult(report).changes)
    }

    @Test fun correctedWeekAndNewlyScheduledExamAreReportedOnce(){
        val pending=first.copy(lastCalendarCheck=10,lessons=emptyList(),exams=emptyList(),
            partialLessons=true,skippedLessons=listOf("实验 · 上课周次缺失或无效"),unscheduled=listOf("实验"))
        val result=first.copy(attempt=20,lastCalendarCheck=20,lessonTime=20,examTime=20).mergeCalendar(pending,Data())
        val batch=result.state.recordChanges(pending,result.data).recordImportResult(pending).changes.single()
        assertEquals(2,batch.repaired.size)
        assertTrue(batch.entries.isEmpty())
        assertTrue(batch.problems.isEmpty())
        assertFalse(result.state.retryAllowed())
    }

    @Test fun conflictsRetryUntilResolvedButNeverReverseManualDeletion(){
        val other=b.copy(id="manual",place="个人地点")
        val held=first.copy(lastCalendarCheck=10).mergeCalendar(AcademicSnapshot(),Data(courses=listOf(other)))
        assertEquals(listOf(b.id),held.state.retryRows)
        assertTrue(held.state.retryAllowed())
        val partial=held.state.copy(attempt=20,lastCalendarCheck=20,lessonTime=20).mergeCalendar(held.state,held.data)
        assertEquals(listOf(b.id),partial.state.retryRows)
        val released=partial.data.revise("移除手工安排",listOf(other),emptyList())
        val fixed=partial.state.copy(attempt=30,lessonTime=30,examTime=30,lastCalendarCheck=30).mergeCalendar(partial.state,released)
        assertEquals(1,fixed.state.repairedRows.size)
        assertFalse(fixed.state.hasCalendarBacklog())
        val removed=fixed.data.revise("删除",listOf(b),emptyList())
        val protected=fixed.state.mergeCalendar(fixed.state,removed)
        assertTrue(protected.state.repairedRows.isEmpty())
        assertFalse(protected.state.hasCalendarBacklog())
        assertSame(removed,protected.data)
    }

    @Test fun blockedRescheduleNotifiesAfterPersonalConflictClears(){
        val v=initial()
        val extra=seat.copy(id="mine",name="个人安排",exam=false)
        val d=v.data.revise("临时安排",emptyList(),listOf(extra))
        val blocked=v.state.next().mergeCalendar(v.state,d)
        assertTrue(seat.id in blocked.state.retryRows)
        val free=blocked.data.revise("移除冲突",listOf(extra),emptyList())
        val fixed=blocked.state.copy(attempt=30,lessonTime=30,examTime=30).mergeCalendar(blocked.state,free)
        assertEquals("座位 3",fixed.data.courses.single{it.id==b.id}.memo)
        assertTrue("已补齐考试" in fixed.state.repairedRows.single())
        assertTrue(fixed.state.retryRows.isEmpty())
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
