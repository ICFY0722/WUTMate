package cn.wutmate.io

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.io.ByteArrayOutputStream

/** Bounded read-only OLE/BIFF8 reader for legacy Excel exports. Only Workbook cell records. */
internal object LegacySheet {
    private fun ByteArray.u16(at:Int)=(this[at].toInt() and 255) or ((this[at+1].toInt() and 255) shl 8)
    private fun ByteArray.i32(at:Int)=u16(at) or (u16(at+2) shl 16)
    private fun ByteArray.f64(at:Int)=ByteBuffer.wrap(this,at,8).order(ByteOrder.LITTLE_ENDIAN).double
    fun read(data:ByteArray):SheetData {
        require(data.size>=512 && data.u16(30) in listOf(9,12)){"不支持的旧版表格"}
        val sector=1 shl data.u16(30)
        fun offset(s:Int):Int {
            require(s>=0 && s<data.size/sector-1)
            return (s+1)*sector
        }
        val fat=mutableListOf<Int>()
        val count=data.i32(44)
        require(count in 1..109){"表格较大，请另存为新版格式"}
        repeat(count) {i->
            val pos=offset(data.i32(76+4*i))
            repeat(sector/4) { j->fat+=data.i32(pos+j*4) }
        }
        fun stream(start:Int,table:List<Int> = fat,block:Int=sector,blob:ByteArray=data,mini:Boolean=false,limit:Int=12_000_000):ByteArray {
            var next=start
            val seen=hashSetOf<Int>()
            val out=ByteArrayOutputStream()
            while(next>=0 && out.size()<limit) {
                require(next in table.indices && seen.add(next))
                val base=if(mini)next*block else offset(next)
                out.write(blob,base,minOf(limit-out.size(),block))
                next=table[next]
            }
            return out.toByteArray()
        }
        val directory=stream(data.i32(48),limit=2_000_000)
        val pos=(0..directory.size-128 step 128).firstOrNull{i->
            val n=directory.u16(i+64)
            n in 4..64 && String(directory,i,n-2,Charsets.UTF_16LE) in listOf("Workbook","Book")
        }?:throw IllegalArgumentException("找不到可读工作表")
        val start=directory.i32(pos+116);val size=directory.i32(pos+120)
        require(size in 1..12_000_000)
        val bytes=if(size>=data.i32(56)) stream(start,limit=size)
        else {
            val map=stream(data.i32(60),limit=1_000_000)
            val root=stream(directory.i32(116))
            stream(start,(0..map.size-4 step 4).map{map.i32(it)},64,root,true,size)
        }
        require(bytes.size==size){"工作表被截断，请重新导出"}
        return workbook(bytes)
    }

    private fun numeric(value:Double):SheetCell {
        require(value.isFinite()){"表格数值异常，请核对原件"}
        return SheetCell(if(value%1.0==0.0 && value in -1e15..1e15)value.toLong().toString() else value.toString(),true)
    }
    private fun rk(k:Int):SheetCell {
        val x=if(k and 2!=0)(k shr 2).toDouble()else Double.fromBits((k and -4).toLong() shl 32)
        return numeric(if(k and 1!=0)x/100 else x)
    }

    /** Only a continuation inside a character run starts with an encoding flag.
     * Rich-text runs and phonetic extensions are skipped, never interpreted. */
    private class Shared(private val bytes:ByteArray,start:Int,private var end:Int){
        private var pos=start
        private fun advance() {
            require(end+4<=bytes.size && bytes.u16(end)==0x003c){"共享文本不完整，请另存为新版表格"}
            val len=bytes.u16(end+2)
            pos=end+4
            end=pos+len
            require(len>0 && end<=bytes.size){"共享文本已损坏"}
        }
        private fun part(size:Int):Int {
            if(pos==end)advance()
            require(pos+size<=end){"共享文本格式异常"}
            return pos.also{pos+=size}
        }
        private fun skip(count:Int){
            require(count in 0..bytes.size)
            var left=count
            while(left>0){
                if(pos==end)advance()
                val n=minOf(left,end-pos)
                pos+=n
                left-=n
            }
        }
        fun read():List<SheetCell>{
            part(4)
            val n=bytes.i32(part(4))
            require(n in 0..30_000){"表格共享文本过多"}
            return List(n){
                var left=bytes.u16(part(2))
                val flags=bytes[part(1)].toInt()
                val runs=if(flags and 8!=0)bytes.u16(part(2))else 0
                val extra=if(flags and 4!=0)bytes.i32(part(4))else 0
                var wide=flags and 1!=0
                val text=StringBuilder()
                while(left>0){
                    if(pos==end){
                        advance()
                        wide=bytes[part(1)].toInt() and 1!=0
                    }
                    val width=if(wide)2 else 1
                    val count=minOf(left,(end-pos)/width)
                    require(count>0){"表格字符被截断，请重新导出"}
                    text.append(String(bytes,pos,count*width,if(wide)Charsets.UTF_16LE else Charsets.ISO_8859_1))
                    pos+=count*width
                    left-=count
                }
                skip(runs*4)
                skip(extra)
                SheetCell(text.toString())
            }
        }
    }

    internal fun workbook(bytes:ByteArray):SheetData {
        var strings=emptyList<SheetCell>()
        val rows=sortedMapOf<Int,MutableMap<Int,SheetCell>>()
        var i=0
        var sheet=false
        var output=SheetRows()
        fun cell(row:Int,col:Int,value:SheetCell?){
            if(row>=SheetRows.MAX_ROWS || col>=SheetRows.MAX_COLUMNS){output.clipped=true;return}
            if(value==null)output.check=true
            val cells=rows.getOrPut(row){mutableMapOf()}
            if(cells.put(col,value?:SheetCell("[待核]"))!=null)output.check=true
        }
        while(i+4<=bytes.size) {
            val code=bytes.u16(i)
            val len=bytes.u16(i+2)
            val p=i+4
            i=p+len
            require(i<=bytes.size){"表格记录被截断，请重新导出"}
            when(code) {
                0x002f->throw IllegalArgumentException("请先在本机解密表格")
                0x0022->if(!sheet) {
                    require(len>=2 && bytes.u16(p) in 0..1){"表格日期格式无法确认"}
                    output=SheetRows(bytes.u16(p)==1)
                }
                0x0809->if(len>=4&&bytes.u16(p+2)==16)sheet=true
                0x000a->if(sheet)break
                0x00fc->if(!sheet)strings=Shared(bytes,p,i).read()
                0x00bd->if(sheet){
                    require(len>=12 && (len-6)%6==0){"表格数字列不完整"}
                    val row=bytes.u16(p)
                    val first=bytes.u16(p+2)
                    val count=(len-6)/6
                    require(first+count-1==bytes.u16(i-2) && count<=256){"表格数字列不匹配"}
                    repeat(count){k->cell(row,first+k,rk(bytes.i32(p+6+k*6)))}
                }
                0x00fd,0x0203,0x027e,0x0204 -> if(sheet) {
                    val minimum=when(code){0x0204->8;0x0203->14;else->10}
                    require(len>=minimum){"表格单元格不完整"}
                    val value=when(code) {
                        0xfd->strings.getOrNull(bytes.i32(p+6))
                        0x203->numeric(bytes.f64(p+6))
                        0x27e->rk(bytes.i32(p+6))
                        else->{
                            val n=bytes.u16(p+6)
                            when {
                                len==8+n->SheetCell(String(bytes,p+8,n,charset("GB18030")))
                                len==9+n && bytes[p+8].toInt()==0->SheetCell(String(bytes,p+9,n,Charsets.ISO_8859_1))
                                len==9+2*n && bytes[p+8].toInt()==1->SheetCell(String(bytes,p+9,2*n,Charsets.UTF_16LE))
                                else->null
                            }
                        }
                    }
                    cell(bytes.u16(p),bytes.u16(p+2),value)
                }
            }
        }
        for(values in rows.values){
            output.row(values)
            if(output.full)break
        }
        return output.result()
    }
}
