package cn.wutmate.domain

import org.junit.Assert.*
import org.junit.Test

class TimetableTest {
    private val term=Term(parseDay("2026-09-07")!!)
    private fun one(s:String)=TimetableImport.parse(s,term).single()

    @Test fun disconnectedRangesAndParityStayIntact(){
        val text="课程名称\t星期\t教学周\t节次\t单双周\n计算机导论\t星期四\t第 1–4 周、第 6 至 12 周\t第1、2节\t双"
        val row=one(text)
        assertTrue(row.accepted)
        val c=requireNotNull(row.candidate(term))
        assertEquals(listOf(2,4,6,8,10,12),c.weeks)
        assertEquals(1,c.fromSlot);assertEquals(2,c.toSlot)
        val odd=one("课程名,星期,周次,节次\n大学体育,周一,１－１６周（单）,03-04")
        assertEquals((1..16 step 2).toList(),odd.candidate(term)?.weeks)
    }

    @Test fun mixedParityAndDiscontinuousPeriodsAreNotSilentlyBroadened(){
        val header="课程名\t星期\t周次\t节次\n"
        val a=one(header+"微积分\t周三\t第1-6周(单)、第7-12周(双)\t3-4")
        assertFalse(a.accepted);assertNull(a.candidate(term))
        val b=one(header+"微积分\t周三\t第1-8周\t第1、3节")
        assertFalse(b.accepted);assertNull(b.candidate(term))
        assertTrue(b.caution.contains("连续节次"))
    }

    @Test fun unrelatedDatesAndSlotNumbersCannotOverrideClockColumns(){
        val row=one("课 程 名 称,备注,星期,周次,开始时间,结束时间\n第二外语,2027-01-01登记第4节,周五,2-6,08:20,09:10")
        val c=requireNotNull(row.candidate(term))
        assertTrue(row.accepted)
        assertEquals(0L,c.onDay);assertEquals(0,c.fromSlot);assertEquals(500,c.start);assertEquals(550,c.end)
    }

    @Test fun conflictBetweenDateAndDayOrSlotAndTimeRequiresReview(){
        val a=one("课程名,日期,星期,开始,结束\n物理,2026-09-07,周二,08:00,08:45")
        assertFalse(a.accepted);assertTrue(a.caution.contains("星期"))
        val b=one("课程名,星期,周次,节次,开始,结束\n高数,周二,1-6,1-2,10:30,11:40")
        assertFalse(b.accepted);assertTrue(b.caution.contains("时刻"))
    }

    @Test fun quotedEscapesChineseDelimitersAndExtraColumns(){
        val a=one("\uFEFF课程名称,上课星期,周次,节次,教师\n\"课程\"\"甲\"\"\",星期一,\"1,3,5\",2-3,测试教师")
        assertEquals("课程\"甲\"",a.name)
        assertEquals(listOf(1,3,5),a.candidate(term)?.weeks)
        val b=one("课程名称，星期，周次，节次\n实验课，星期六，1-12周，3-4")
        assertTrue(b.accepted);assertEquals(6,b.weekday)
        val c=one("课程名,星期,周次,节次\n软件测试,周三,1,3,5,5-6")
        assertFalse(c.accepted);assertTrue(c.caution.contains("数据列"))
    }

    @Test fun anyOpticalTableNeedsPositiveSelection(){
        val table="课程名称\t日期\t开始\t结束\n数据结构\t2026-09-07\t10:00\t11:30"
        assertTrue(one(table).accepted)
        val preview=TimetableImport.preview(table,term,manual=true)
        assertFalse(preview.rows.single().accepted)
        assertNotNull(preview.rows.single().candidate(term))
        assertFalse(preview.truncated)
        val exam=one("考试科目\t日期\t开始\t结束\n数据结构\t2026-09-07\t10:00\t11:30")
        assertFalse(requireNotNull(exam.candidate(term)).sameMeeting(requireNotNull(one(table).candidate(term))))
    }

    @Test fun severalFreeTextRangesAndNoInventedFirstDay(){
        val a=one("大学物理 周三 第1-4周、6-8周 第3-4节 教师：王老师 教二楼302")
        assertFalse(a.accepted)
        val c=requireNotNull(a.candidate(term))
        assertEquals(listOf(1,2,3,4,6,7,8),c.weeks)
        assertEquals("王老师",c.teacher);assertEquals("教二楼302",c.place)
        val b=one("课程名\t周次\t节次\n高数\t1-16周\t1-2")
        assertFalse(b.accepted);assertEquals(0,b.weekday)
    }

    @Test fun gridIndexPreservesEmptyColumnsAndSessions(){
        val rows=TimetableImport.parse("时段\t节次\t星期一\t星期二\t星期三\t星期四\n上午\t第3-4节\t\t第二外语 1-6周\t\t体育 2-8周",term)
        assertEquals(2,rows.size)
        assertEquals(listOf(2,4),rows.map {it.weekday})
        assertEquals(listOf("第二外语","体育"),rows.map{it.name})
        assertTrue(rows.all{!it.accepted && it.candidate(term)?.fromSlot==3 && it.last==4})
    }

    private fun word(x:Int,y:Int,s:String,width:Int=40)=TimetableWord(x-width/2,x+width/2,y,s)
    private val header=listOf(word(200,40,"周一"),word(400,40,"周二"),word(600,40,"周三"),word(800,40,"周四"))

    @Test fun opticalGeometryAssignsSparseWeekdaysAndJoinsLabelledRows(){
        val page=TimetableGrid.render(listOf(header,
            listOf(word(400,120,"线性代数")),
            listOf(word(45,154,"第1-2节"),word(400,155,"1-8周")),
            listOf(word(400,185,"鉴一203")),
            listOf(word(45,320,"第3-4节"),word(800,320,"编译原理")),
            listOf(word(800,350,"2-12周"))))
        val rows=TimetableImport.parse(page,term)
        assertEquals(page,2,rows.size)
        assertEquals(listOf(2,4),rows.map { it.weekday })
        assertEquals(listOf(1,3),rows.map{it.first})
        assertEquals("鉴一203",rows.first().candidate(term)?.place)
        assertTrue(rows.none{it.accepted})
    }

    @Test fun noDurationFromHeightOrWeekdayFromAmbiguousColumn(){
        val page=TimetableGrid.render(listOf(header,
            listOf(word(800,150,"英语 1-4周")),
            listOf(word(500,280,"数学 2-6周",350))))
        val rows=TimetableImport.parse(page,term)
        assertEquals(4,rows[0].weekday);assertEquals(0,rows[0].first)
        assertEquals(0,rows[1].weekday)
        assertTrue(rows[1].raw.contains("数学"))
        assertTrue(rows.all{it.candidate(term)==null})
    }

    @Test fun truncatedInputIsReportedOnlyWhenRowsWereLeftOut(){
        fun preview(count:Int)=TimetableImport.preview((1..count).joinToString("\n"){"第${it}行"},term)
        assertFalse(preview(180).truncated)
        val overflow=preview(181)
        assertTrue(overflow.truncated);assertEquals(180,overflow.rows.size)
    }
}
