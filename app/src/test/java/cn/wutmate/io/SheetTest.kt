package cn.wutmate.io

import cn.wutmate.domain.Term
import cn.wutmate.domain.TimetableImport
import cn.wutmate.domain.parseDay
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class SheetTest {
    @get:Rule val temp=TemporaryFolder()

    private fun book(vararg entries:Pair<String,String>):File = temp.newFile().also { file->
        ZipOutputStream(file.outputStream()).use { out->
            for((path,xml) in entries){
                out.putNextEntry(ZipEntry(path))
                out.write(xml.toByteArray())
                out.closeEntry()
            }
        }
    }
    private fun sheet(rows:String) = "<worksheet><sheetData>$rows</sheetData></worksheet>"
    private fun course(day:String,mode:String):String {
        val xlsx=book(
            "xl/worksheets/sheet1.xml" to sheet("""
              <row><c r="A1" t="s"><v>0</v></c><c r="B1" t="s"><v>1</v></c><c r="C1" t="s"><v>2</v></c>
                <c r="D1" t="s"><v>3</v></c><c r="E1" t="s"><v>4</v></c></row>
              <row><c r="A2" t="inlineStr"><is><t>线性代数</t></is></c><c r="B2"><v>$day</v></c>
                <c r="C2"><v>0.3333333333</v></c><c r="D2"><f>29/72</f><v>0.40277777778</v></c>
                <c r="E2"><v>42012</v></c></row>"""),
            "xl/sharedStrings.xml" to "<sst>"+listOf("课程名称","日期","开始时间","结束时间","教室")
                .joinToString(""){"<si><t>$it</t></si>"}+"</sst>",
            "xl/workbook.xml" to """<workbook><workbookPr date1904="$mode"/></workbook>"""
        )
        return Sheets.read(xlsx).text
    }
    @Test fun bothExcelDateSystemsReferToTheSameDay() {
        val standard=course("46391","0")
        for((day,mode) in listOf("44929" to "1","44929" to "true","46391" to "false")){
            val value=course(day,mode)
            assertEquals(standard,value)
            val row=TimetableImport.parse(value,Term()).single()
            val c=requireNotNull(row.candidate(Term()))
            assertEquals(parseDay("2027-01-04"),c.onDay)
            assertEquals(480,c.start)
            assertEquals(580,c.end)
        }
    }
    @Test fun numericClassroomIsNotADate() {
        val text=course("46391","0")
        assertTrue(text,text.endsWith("\t42012"))
    }
    @Test fun sharedValuesDoNotExpandAnEntireLargeTableInMemory(){
        val repeated="校".repeat(900)
        val rows=(1..60).joinToString("") {"""<row><c t="s"><v>0</v></c></row>"""}
        val file=book("xl/sharedStrings.xml" to "<sst><si><t>$repeated</t></si></sst>",
            "xl/worksheets/sheet1.xml" to sheet(rows))
        val preview=Sheets.read(file)
        assertTrue(preview.clipped && preview.check)
        val result=preview.text
        assertTrue(result.length<=30_000)
        assertTrue(result.isNotEmpty() && result.lineSequence().all{it==repeated})
    }
    @Test fun namespacedRichTextAndTabsCannotShiftAnotherColumn(){
        val file=book("xl/sharedStrings.xml" to """<x:sst xmlns:x="urn:test"><x:si>
            <x:r><x:t>数值</x:t></x:r><x:rPh><x:t>phonetic</x:t></x:rPh>
            <x:r><x:t>分析</x:t></x:r></x:si></x:sst>""",
            "xl/worksheets/sheet1.xml" to sheet("""
                <row><c r="A1" t="s"><v>0</v></c><c r="C1" t="inlineStr">
                 <is><r><t>教二&#x9;楼</t></r><r><t>205</t></r></is></c><c><v>5</v></c></row>"""))
        val data=Sheets.read(file)
        assertFalse(data.check)
        assertEquals("数值分析\t\t教二 楼205\t5",data.text)
    }
    @Test fun uncertainOrMissingValuesAreNotTreatedAsVerified(){
        val result=Sheets.read(book("xl/worksheets/sheet1.xml" to sheet("""
            <row><c t="s"><v>333</v></c><c t="e"><v>#REF!</v></c>
                 <c><f>UNAVAILABLE()</f></c><c t="inlineStr"><is><t>已确认</t></is></c></row>""")))
        assertEquals("[待核]\t[待核]\t[待核]\t已确认",result.text)
        assertTrue(result.check)
        assertFalse(result.clipped)
    }
    @Test fun multipleSheetsAreSortedAndRequireReview(){
        fun row(n:Int)=sheet("<row><c><v>$n</v></c></row>")
        val result=Sheets.read(book("xl/worksheets/sheet10.xml" to row(10),
            "xl/worksheets/sheet2.xml" to row(2),"xl/worksheets/sheet1.xml" to row(1)))
        assertTrue(result.check)
        assertEquals("1\n2\n10",result.text)
    }
    @Test fun unknownDateSystemAndDeclarationsAreRejected(){
        assertThrows(IllegalArgumentException::class.java){course("44929","unspecified")}
        val file=book("xl/worksheets/sheet1.xml" to
            """<!DOCTYPE worksheet [<!ENTITY room "内容">]><worksheet><row><c><v>&room;</v></c></row></worksheet>""")
        assertThrows(IllegalArgumentException::class.java){Sheets.read(file)}
    }
    @Test fun oversizeCellsDoNotYieldPartialRows(){
        val file=book("xl/worksheets/sheet1.xml" to sheet(
            """<row><c t="inlineStr"><is><t>${"周".repeat(30_001)}</t></is></c></row>"""))
        assertThrows(IllegalArgumentException::class.java){Sheets.read(file)}
    }
    @Test fun sparseOdsCellsAndCoveredColumnsKeepTheirPositions(){
        val result=Sheets.read(book("content.xml" to """
        <root xmlns:table="urn:table" xmlns:text="urn:text">
        <table:table><table:table-row>
            <table:table-cell><text:p>课程表</text:p></table:table-cell>
            <table:table-cell table:number-columns-repeated="2"/>
            <table:covered-table-cell/>
            <table:table-cell><text:p>物理</text:p><text:p>周四</text:p></table:table-cell>
            <table:table-cell table:number-columns-repeated="1024"/>
        </table:table-row></table:table></root>"""))
        assertFalse(result.check)
        assertEquals("课程表\t\t\t\t物理 周四",result.text)
    }
}
