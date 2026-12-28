package cn.wutmate.domain

import org.junit.Assert.*
import org.junit.Test
import java.io.File

class ImportTemplateTest {
    private val templates=sequenceOf(File("../docs/templates"),File("docs/templates"))
        .first { File(it,"classes.csv").isFile }
    private val term=Term(parseDay("2027-01-04")!!)

    private fun read(name:String,line:String):Course {
        val header=File(templates,"$name.csv").readText().trimEnd()
        assertTrue(TimetableImport.parse(header,term).isEmpty())
        val entry=TimetableImport.parse(header+"\n"+line,term).single()
        assertTrue(entry.caution,entry.accepted)
        return requireNotNull(entry.candidate(term))
    }

    @Test fun templatesContainNoSamplesAndAcceptTheDocumentedFormats(){
        val classes=read("classes","程序设计,周一,1-15单周,1-2节,测试教师,教二楼205,鉴湖校区")
        assertEquals((1..15 step 2).toList(),classes.weeks)
        assertEquals(1,classes.weekday)
        assertEquals(1,classes.fromSlot)
        assertEquals(2,classes.toSlot)
        assertEquals("测试教师",classes.teacher)
        val session=read("session","线性代数,2027-01-04,08:00,09:40,测试教师,教二楼205,鉴湖校区")
        assertEquals(term.monday,session.onDay)
        assertEquals(480,session.start)
        assertEquals(580,session.end)
        assertFalse(session.exam)
        val exam=read("exams","高等数学,2027-01-06,14:00,16:00,,301,鉴湖校区")
        assertEquals(term.monday+2,exam.onDay)
        assertEquals(840,exam.start)
        assertEquals("301",exam.place)
        assertTrue(exam.exam)
    }
}
