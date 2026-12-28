package cn.wutmate.domain

import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class OfficeChangesTest {
    private val day=parseDay("2026-09-07")!!
    private val a=Course(id="jw_a",name="实验",place="甲楼",onDay=day)
    private val b=Course(id="jw_b",exam=true,name="算法",place="东楼",onDay=day+50,memo="本科教务考试 · 座位 8")
    private val old=AcademicSnapshot(owner="demo",term="2026-2027-1",auto=true,lessons=listOf(a),exams=listOf(b),
        attempt=10,lessonTime=10,examTime=10)
    private val remote=old.copy(lessons=listOf(a.copy(id="jw_c",onDay=day+1,start=600,end=700,place="乙楼",teacher="李老师")),
        exams=listOf(b.copy(id="jw_d",place="西楼",memo="本科教务考试 · 座位 16")),attempt=20,lessonTime=20,examTime=20)
    private fun AcademicSnapshot.compare(prior:AcademicSnapshot=old)=recordChanges(prior,Data()).changes
    @Test fun silentBaselineStaleSameTermAndOwnerGuards(){
        assertTrue(old.compare(AcademicSnapshot()).isEmpty())
        assertTrue(remote.compare(old.copy(lessonTime=0,examTime=0)).isEmpty())
        assertTrue(remote.copy(attempt=30).compare().isEmpty())
        assertTrue(remote.copy(expired=true).compare().isEmpty())
        assertTrue(remote.copy(owner="other").compare().isEmpty())
        assertTrue(remote.copy(term="next").compare().isEmpty())
        assertTrue(old.copy(attempt=20,examTime=20,lessonTime=20).compare().isEmpty())
    }
    @Test fun combinedNotificationIdentifiesEachChangedField(){
        val first=old.mergeCalendar(AcademicSnapshot(),Data())
        val second=remote.mergeCalendar(first.state,first.data)
        val batch=second.state.recordChanges(first.state,second.data).changes.single()
        assertEquals(2,batch.entries.size)
        val text=batch.preview()
        for(s in listOf("考试 · 算法","座位 8 → 16","考场 东楼 → 西楼","教室 甲楼 → 乙楼",
            "2026-09-07 周一 08:00","2026-09-08 周二 10:00","教师 未公布 → 李老师"))assertTrue(s,s in text)
        assertFalse("未自动写入" in text)
    }
    @Test fun staleModuleDoesNotReplayAndUnchangedPollKeepsHistory(){
        val first=remote.copy(lessonTime=10,lessons=old.lessons).recordChanges(old,Data())
        assertTrue("算法" in first.changes.single().entries.single())
        val restored=Json.decodeFromString(AcademicSnapshot.serializer(),Json.encodeToString(AcademicSnapshot.serializer(),first))
        val next=restored.copy(attempt=30,examTime=30).recordChanges(restored,Data())
        assertEquals(first.changes,next.changes)
        assertEquals(2,next.copy(lessonTime=30,lessons=remote.lessons).compare(next).size)
    }
    @Test fun changedButConflictingExamShowsOfficialDiffWithoutPersonalData(){
        val first=old.mergeCalendar(AcademicSnapshot(),Data())
        val manual=b.copy(memo="私人备注",place="我的房间")
        val changed=first.data.revise("手动",listOf(b),listOf(manual))
        val merged=remote.mergeCalendar(first.state,changed)
        val batch=merged.state.recordChanges(first.state,merged.data).changes.single()
        assertTrue("待核对" in batch.entries.first())
        assertFalse("私人" in batch.preview() || "我的房间" in batch.preview())
        assertTrue("座位 8 → 16" in batch.preview())
    }
    @Test fun missingIsUnconfirmedAndIncompleteCourseListsNeverClaimRemoval(){
        val missing=remote.copy(lessons=emptyList(),exams=emptyList(),unscheduled=listOf("算法"))
        val text=missing.compare().single().preview()
        assertTrue("本次未返回" in text && "时间待定" in text)
        assertFalse("取消" in text)
        assertEquals(1,missing.copy(partialLessons=true).compare().single().entries.size)
    }
    @Test fun previouslyEmptyExamListAndNewlyScheduledExam(){
        val empty=old.copy(exams=emptyList())
        val next=old.copy(attempt=20,examTime=20)
        assertTrue("新增考试" in next.compare(empty).single().preview())
        assertTrue("已排定考试" in next.compare(empty.copy(unscheduled=listOf("算法"))).single().preview())
        assertTrue("考试待核对" in next.copy(exams=emptyList(),unscheduled=listOf("算法")).compare(empty).single().preview())
    }
    @Test fun longBatchKeepsFullListAndShortPreview(){
        val many=(1..10).map{a.copy(id="jw_$it",name="新课$it",onDay=day+it)}
        val past=(1..15).map{OfficeChanges(it.toLong(),old.term,listOf("旧记录"))}
        val history=old.copy(attempt=22,lessonTime=22,lessons=many+listOf(a)).compare(old.copy(changes=past))
        assertEquals(12,history.size)
        assertEquals(10,history.first().entries.size)
        assertTrue("还有 7 项" in history.first().preview())
    }
}
