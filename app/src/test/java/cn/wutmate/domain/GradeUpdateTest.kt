package cn.wutmate.domain

import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class GradeUpdateTest {
    private val a=SchoolGrade("微积分","待发布","3","第一学期","必修","one")
    private val b=SchoolGrade("英语","优","2","第一学期","必修","two")
    private val first=AcademicSnapshot(owner="test",term="term1",gradeTime=1,attempt=1,grades=listOf(a,b))
    private fun AcademicSnapshot.read(vararg rows:SchoolGrade)=copy(grades=rows.toList(),attempt=attempt+1,gradeTime=attempt+1).recordGrades(this)
    @Test fun baselineAndIdentityAreRequired(){
        val results=first.copy(attempt=2,gradeTime=2,grades=listOf(a.copy(result="89")))
        assertTrue(results.recordGrades(AcademicSnapshot()).gradeHistory.isEmpty())
        assertTrue(results.recordGrades(first.copy(gradeTime=0)).gradeHistory.isEmpty())
        assertTrue(results.copy(owner="other").recordGrades(first).gradeHistory.isEmpty())
        assertTrue(results.copy(expired=true).recordGrades(first).gradeHistory.isEmpty())
        assertTrue(results.copy(attempt=3).recordGrades(first).gradeHistory.isEmpty())
        assertTrue(results.recordGrades(first.copy(grades=emptyList())).gradeHistory.isNotEmpty())
    }
    @Test fun placeholdersAreNotResultsButZeroAndLetterGradesAre(){
        for(v in listOf("","待发布","暂未公布","成绩未录入","—","-","N/A","--","未出成绩","暂无成绩","***","-1")){
            assertNull(v,a.copy(result=v).mark())
        }
        assertEquals("0 分",a.copy(result="0.0").mark())
        assertEquals("89.5 分",a.copy(result="89.50分").mark())
        assertEquals("优秀",a.copy(result="优秀").mark())
        assertEquals("不及格",a.copy(result="不及格").mark())
        assertEquals("A+",a.copy(result="A+").mark())
    }
    @Test fun newGradeAndCorrectionsWithoutNumericFormattingNoise(){
        val score=a.copy(result="89")
        val posted=first.read(b,score)
        val text=posted.gradeHistory.single().preview()
        assertTrue("微积分" in text && "89 分" in text && "英语" !in text)
        val restart=Json.decodeFromString(AcademicSnapshot.serializer(),Json.encodeToString(AcademicSnapshot.serializer(),posted))
        val again=restart.read(score.copy(result="89.00"),b)
        assertEquals(posted.gradeHistory,again.gradeHistory)
        val corrected=again.read(b,score.copy(result="91"))
        assertTrue("更正 89 分 → 91 分" in corrected.gradeHistory.first().preview())
        assertEquals(2,corrected.gradeHistory.size)
    }
    @Test fun sameNameNewSemesterCodeAndRetakeAreSeparate(){
        val extra=b.copy(code="other")
        val later=b.copy(term="第二学期")
        val retake=b.copy(retake="补考",result="合格")
        val result=first.copy(term="term2",grades=listOf(b,extra,later,retake,retake),attempt=2,gradeTime=2).recordGrades(first)
        val batch=result.gradeHistory.single()
        assertEquals(3,batch.entries.size)
        assertTrue("补考" in batch.preview() && "合格" in batch.preview())
        assertFalse("更正" in batch.preview())
    }
    @Test fun legacyNamesMigrateWithoutReplayingOldResults(){
        val legacy=first.copy(grades=listOf(b.copy(code="")))
        val again=legacy.read(b,b.copy(retake="重修"))
        assertTrue("重修" in again.gradeHistory.single().entries.single())
        assertTrue(legacy.read(b).gradeHistory.isEmpty())
    }
    @Test fun transientOmissionsAndWithdrawnMarksDoNotReannounce(){
        val shown=first.read(a.copy(result="92"),b)
        val partial=shown.read(b)
        val waiting=partial.read(b,a)
        val restored=waiting.read(b,a.copy(result="92"))
        assertEquals(shown.gradeHistory,restored.gradeHistory)
        assertTrue(restored.retainedGrades.isEmpty())
        assertTrue(waiting.read(b,a.copy(result="93")).gradeHistory.first().preview().contains("92 分 → 93 分"))
    }
    @Test fun mutedChangesAreRecordedAndNotReplayedWhenEnabled(){
        val off=first.copy(gradeAlerts=false).read(b,a.copy(result="0"))
        assertEquals(1,off.gradeHistory.size)
        val on=off.copy(gradeAlerts=true).read(*off.grades.toTypedArray())
        assertEquals(off.gradeHistory,on.gradeHistory)
    }
    @Test fun simultaneousResultsInOneBoundedNotification(){
        val many=(1..8).map{a.copy(name="实验$it",code="id$it",result="合格")}
        val batch=first.read(*many.toTypedArray()).gradeHistory.single()
        assertEquals(8,batch.entries.size)
        assertTrue("还有 3 项" in batch.preview())
        assertFalse("实验8" in batch.preview())
    }
}
