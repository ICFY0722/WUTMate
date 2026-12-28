package cn.wutmate.domain

import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class GradeReportTest {
    private fun row(score:String,units:String="1",name:String="数学",term:String="2026-2027-1",code:String=name,tag:String="")=
        SchoolGrade(name,score,units,term,"必修",code,tag)
    private fun report(vararg grades:SchoolGrade)=AcademicSnapshot(grades=grades.toList()).gradeReport
    @Test fun numericBoundariesAndFractionalMarks(){
        for((raw,point) in listOf("0" to "0.00","59.99" to "0.00","60" to "1.00","79" to "2.90",
            "80" to "3.00","90" to "4.00","96.5分" to "4.65","１００" to "5.00")){
            val stats=report(row(raw)).overall
            assertEquals(raw,point,stats.gpa)
            assertEquals(if(point=="0.00")"0" else "1",stats.earned)
        }
    }
    @Test fun schoolLevelConversions(){
        val values=mapOf("优秀" to 95,"良好" to 85,"中等" to 75,"及格" to 65,
            "不及格" to 50,"合格" to 80,"不合格" to 50)
        for((label,percent) in values){
            val stats=report(row(label)).overall
            assertEquals("$percent.00",stats.weighted)
            assertEquals(report(row(percent.toString())).overall.gpa,stats.gpa)
        }
    }
    @Test fun weightedMeansIncludeFailureButCreditIsOnlyEarnedForPass(){
        val s=report(row("90","3"),row("良好","1.5","物理"),row("40","0.5","化学")).overall
        assertEquals("3.45",s.gpa)
        assertEquals("83.50",s.weighted)
        assertEquals("4.5",s.earned)
        assertEquals("5",s.attempted)
        assertEquals(1,s.failed)
    }
    @Test fun malformedMissingOrPendingDoNotDiluteMeans(){
        val s=report(row("待发布"),row("101"),row("A"),row("0","0"),row("75","-"),
            row("89","-3"),row("缓考"),row("未录入"),row("87","1e99")).overall
        assertNull(s.gpa)
        assertNull(s.weighted)
        assertEquals("0",s.earned)
        assertEquals(9,s.excluded)
        assertTrue(s.rows.all{it.note.isNotBlank()})
    }
    @Test fun distinctTermsAndDistinctCodesStaySeparate(){
        val grades=report(row("85",code="A"),row("75",code="B"),row("100",term="2026-2027-2",code="C"))
        assertEquals(listOf("2026-2027-2","2026-2027-1"),grades.terms)
        assertEquals("3",grades.overall.earned)
        assertEquals("3.67",grades.overall.gpa)
        assertEquals("3.00",grades.summary("2026-2027-1").gpa)
        assertEquals("100.00",grades.summary("2026-2027-2").weighted)
    }
    @Test fun passingMakeupCountsOnceAndDeferredIsRegular(){
        val a=row("55","3")
        val b=a.copy(retake="补考",result="83")
        val s=report(b,a,b).overall
        assertEquals("1.00",s.gpa)
        assertEquals("60.00",s.weighted)
        assertEquals("3",s.earned)
        assertEquals(1,s.rows.count{s.includes(it)})
        assertEquals("3.30",report(b.copy(retake="缓考")).overall.gpa)
    }
    @Test fun failedMakeupFollowedByRetakeUsesActualScoreAndOnePoint(){
        val a=row("55","2").copy(subject="same")
        val b=a.copy(result="52",retake="补考")
        val c=a.copy(result="92",code="other section",retake="重修",term="2026-2027-2")
        val s=report(c,b,a)
        assertEquals("92.00",s.overall.weighted)
        assertEquals("1.00",s.overall.gpa)
        assertEquals("2",s.overall.earned)
        assertEquals("0",s.summary(a.term).earned)
        assertEquals("1.00",s.summary(c.term).gpa)
    }
    @Test fun higherScoreAfterPassAndFirstPassPolicies(){
        val a=row("70","2")
        val b=a.copy(result="95",term="2026-2027-2",retake="重修")
        val s=report(b,a)
        assertEquals("4.50",s.overall.gpa)
        assertEquals("2.00",s.summary(firstPass=true).gpa)
        assertEquals("2",s.overall.earned)
        assertEquals("4.50",s.summary(b.term).gpa)
    }
    @Test fun unknownCodesDoNotCollapseSameNamesAcrossSemesters(){
        val a=row("80",code="")
        val b=a.copy(term="2026-2027-2")
        assertEquals("2",report(a,b).overall.earned)
        assertEquals("1",report(a,b.copy(retake="重修")).overall.earned)
    }
    @Test fun noStaleAggregatesAfterCorrectionOrRestart(){
        val old=AcademicSnapshot(grades=listOf(row("待发布")))
        assertNull(old.gradeReport.overall.gpa)
        val fresh=old.copy(grades=listOf(row("90")))
        assertEquals("4.00",fresh.gradeReport.overall.gpa)
        val revised=fresh.copy(grades=listOf(row("95")))
        val json=Json.encodeToString(AcademicSnapshot.serializer(),revised)
        assertFalse(json.contains("gradeReport"))
        assertEquals("4.50",Json.decodeFromString(AcademicSnapshot.serializer(),json).gradeReport.overall.gpa)
    }
}
