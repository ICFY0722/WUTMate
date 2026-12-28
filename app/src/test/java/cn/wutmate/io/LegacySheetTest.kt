package cn.wutmate.io

import cn.wutmate.domain.Term
import cn.wutmate.domain.TimetableImport
import cn.wutmate.domain.parseDay
import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class LegacySheetTest {
    private fun two(n:Int)=byteArrayOf(n.toByte(),(n ushr 8).toByte())
    private fun four(n:Int)=two(n)+two(n ushr 16)
    private fun rec(id:Int,body:ByteArray=byteArrayOf())=two(id)+two(body.size)+body
    private fun begin()=rec(0x0809,two(0x0600)+two(16))
    private fun text(s:String)=two(s.length)+byteArrayOf(1)+s.toByteArray(Charsets.UTF_16LE)
    private fun label(row:Int,col:Int,s:String)=rec(0x0204,two(row)+two(col)+two(0)+text(s))
    private fun labels(row:Int,col:Int,idx:Int)=rec(0x00fd,two(row)+two(col)+two(0)+four(idx))
    private fun number(row:Int,col:Int,x:Double):ByteArray {
        val value=ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putDouble(x).array()
        return rec(0x0203,two(row)+two(col)+two(0)+value)
    }
    private fun packed(n:Int)=two(0)+four((n shl 2) or 2)

    private fun container(records:ByteArray):ByteArray{
        val data=ByteBuffer.allocate(11*512).order(ByteOrder.LITTLE_ENDIAN)
        data.put(byteArrayOf(0xd0.toByte(),0xcf.toByte(),0x11,0xe0.toByte(),0xa1.toByte(),0xb1.toByte(),0x1a,0xe1.toByte()))
        data.putShort(30,9)
        data.putInt(44,1)
        data.putInt(48,1)
        data.putInt(56,4096)
        data.putInt(76,0)
        data.putInt(512,-3)
        data.putInt(516,-2)
        for(i in 2..9)data.putInt(512+i*4,if(i==9)-2 else i+1)
        val pos=1024+128
        data.position(pos)
        data.put("Workbook\u0000".toByteArray(Charsets.UTF_16LE))
        data.putShort(pos+64,18)
        data.putInt(pos+116,2)
        data.putInt(pos+120,4096)
        data.position(1536)
        data.put(records)
        return data.array()
    }

    @Test fun nativeCellsAndPackedDateInFirstSheet(){
        val headers=listOf("课程名称","教室","日期","开始时间","结束时间")
        val header=headers.mapIndexed{i,v->label(0,i,v)}.reduce{a,b->a+b}
        val packed=rec(0xbd,two(1)+two(1)+packed(40501)+packed(44929)+two(2))
        val records=rec(0x22,two(1))+begin()+header+label(1,0,"通信原理")+packed+
            number(1,3,8.0/24)+number(1,4,9.0/24)+rec(10)+begin()+label(0,0,"次表")+rec(10)
        val result=LegacySheet.read(container(records))
        assertFalse(result.check)
        val row=TimetableImport.parse(result.text,Term()).single()
        val c=requireNotNull(row.candidate(Term()))
        assertEquals("通信原理",c.name)
        assertEquals("40501",c.place)
        assertEquals(parseDay("2027-01-04"),c.onDay)
        assertEquals(480,c.start)
        assertEquals(540,c.end)
        assertFalse("次表" in result.text)
    }

    @Test fun textCanChangeEncodingAcrossContinuationRecords(){
        val prefix=rec(0xfc,four(2)+four(2)+two(4)+byteArrayOf(0)+"AI".toByteArray())
        val tail=rec(0x3c,byteArrayOf(1)+"基础".toByteArray(Charsets.UTF_16LE))
        val next=rec(0x3c,text("实验"))
        val records=prefix+tail+next+begin()+labels(0,0,0)+labels(0,2,1)+rec(10)
        assertEquals("AI基础\t\t实验",LegacySheet.workbook(records).text)
    }

    @Test fun truncatedRecordsAndMissingStringBlocksAreRejected(){
        val prefix=rec(0xfc,four(1)+four(1)+two(4)+byteArrayOf(1)+"测".toByteArray(Charsets.UTF_16LE))
        assertThrows(IllegalArgumentException::class.java){LegacySheet.workbook(prefix+begin())}
        assertThrows(IllegalArgumentException::class.java){LegacySheet.workbook(begin()+rec(0xfd,ByteArray(8)))}
        assertThrows(IllegalArgumentException::class.java){LegacySheet.workbook(begin()+two(0x203)+two(14)+two(1))}
        assertThrows(IllegalArgumentException::class.java){LegacySheet.workbook(begin()+rec(0xbd,ByteArray(13)))}
    }

    @Test fun repeatedReferencesDoNotMultiplyLegacyText(){
        val text="籍".repeat(640)
        val header=rec(0xfc,four(80)+four(1)+text(text))
        val rows=(0..79).map{labels(it,0,0)}.reduce{a,b->a+b}
        val data=LegacySheet.workbook(header+begin()+rows+rec(10))
        assertTrue(data.clipped&&data.check)
        assertTrue(data.text.length<=30_000 && data.text.lines().all{it==text})
    }
}
