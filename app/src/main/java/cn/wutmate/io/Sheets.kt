package cn.wutmate.io

import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.helpers.DefaultHandler
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.StringReader
import java.util.zip.ZipInputStream
import javax.xml.parsers.SAXParserFactory

/** Read OOXML and OpenDocument values only. Never evaluate expressions, follow
 * package relationships, or unpack archive paths to the filesystem. */
internal object Sheets {
    private val workbookParts=Regex("""xl/worksheets/sheet[0-9]+\.xml|xl/(?:workbook|sharedStrings)\.xml|content\.xml""")

    fun read(file:File):SheetData {
        val parts=linkedMapOf<String,ByteArray>()
        var bytes=0
        var files=0
        ZipInputStream(file.inputStream().buffered()).use{zip->
            val buf=ByteArray(16_384)
            while(true) {
                val entry=zip.nextEntry?:break
                require(++files<2000){"表格包含的文件过多"}
                val out=if(workbookParts.matches(entry.name))ByteArrayOutputStream()else null
                while(true) {
                    val n=zip.read(buf)
                    if(n<0)break
                    bytes+=n
                    require(bytes<32_000_000){"表格解压后过大"}
                    if(out!=null) {
                        require(out.size()+n<4_500_000){"工作表过大，请拆分表格"}
                        out.write(buf,0,n)
                    }
                }
                if(out!=null)require(parts.put(entry.name,out.toByteArray())==null){"表格含重复数据，请重新导出"}
                zip.closeEntry()
            }
        }
        val keys=parts.keys.filter{it.startsWith("xl/worksheets/")}
            .sortedBy{it.substringAfterLast("sheet").substringBefore('.').toIntOrNull()?:Int.MAX_VALUE}
        val ods=parts.remove("content.xml")
        require(keys.isNotEmpty() xor (ods!=null)){"请选择可读的工作表"}
        val rows=SheetRows(dateMode(parts.remove("xl/workbook.xml")))
        if(ods!=null){
            readOds(ods,rows)
        }else{
            val shared=sharedStrings(parts.remove("xl/sharedStrings.xml"))
            if(keys.size>10)rows.clipped=true
            for(key in keys.take(10)){
                if(rows.full)break
                rows.nextSheet()
                readSheet(requireNotNull(parts.remove(key)),shared,rows)
            }
        }
        return rows.result()
    }

    private fun xml(data:ByteArray,start:(String,Attributes)->Unit,
                    text:(CharArray,Int,Int)->Unit={_,_,_->},end:(String)->Unit={}) {
        val raw=data.toString(Charsets.UTF_8).removePrefix("\uFEFF")
        require(!raw.contains("<!DOCTYPE",true) && !raw.contains("<!ENTITY",true) && '\u0000' !in raw){"表格包含不支持的声明"}
        val factory=SAXParserFactory.newInstance()
        factory.isNamespaceAware=false
        var depth=0
        val reader=object:DefaultHandler(){
            override fun resolveEntity(publicId:String?,systemId:String?):InputSource =
                throw SAXException("不读取外部实体")
            override fun startElement(uri:String?,localName:String?,qName:String,attributes:Attributes){
                require(++depth<=80){"表格嵌套过深"}
                start(qName.substringAfter(':'),attributes)
            }
            override fun characters(ch:CharArray,offset:Int,length:Int){text(ch,offset,length)}
            override fun endElement(uri:String?,localName:String?,qName:String){
                end(qName.substringAfter(':'))
                depth--
            }
        }
        factory.newSAXParser().parse(InputSource(StringReader(raw)),reader)
    }

    private fun dateMode(book:ByteArray?):Boolean {
        var oldMac=false
        if(book!=null)xml(book,{tag,a->
            if(tag=="workbookPr")oldMac=when(a.getValue("date1904")?.trim()?.lowercase()){
                "1","true"->true
                null,"0","false"->false
                else->throw IllegalArgumentException("表格日期格式无法确认，请另存后重试")
            }
        })
        return oldMac
    }

    private fun sharedStrings(data:ByteArray?):List<String> {
        if(data==null)return emptyList()
        val items=mutableListOf<String>()
        var reading=false
        var phonetic=false
        val value=StringBuilder()
        xml(data,{tag,_->
            when(tag) {
                "si"->value.clear()
                "rPh"->phonetic=true
                "t"->reading=!phonetic
            }
        },{ch,off,len->if(reading)value.append(ch,off,len)},{tag->
            when(tag){
                "t"->reading=false
                "rPh"->phonetic=false
                "si"->{
                    require(items.size<100_000){"共享文本过多，请拆分工作表"}
                    items+=value.toString()
                }
            }
        })
        return items
    }

    private fun readSheet(data:ByteArray,shared:List<String>,out:SheetRows) {
        val cells=mutableMapOf<Int,SheetCell>()
        val value=StringBuilder()
        var row=0
        var column=-1
        var type=""
        var reading=false
        var phonetic=false
        var formula=false
        var inRow=false
        var inCell=false
        xml(data,{tag,a->
            when(tag) {
                "row"->{
                    require(!inRow){"数据行格式有误"}
                    row++
                    if(row>SheetRows.MAX_ROWS)out.clipped=true
                    cells.clear()
                    column=-1
                    inRow=true
                }
                "c"->if(inRow){
                    require(!inCell){"单元格格式有误"}
                    val ref=a.getValue("r")
                    column=if(ref.isNullOrBlank())column+1 else columnIndex(ref)
                    type=a.getValue("t").orEmpty()
                    value.clear()
                    inCell=true
                    formula=false
                }
                "rPh"->phonetic=true
                "f"->if(inCell)formula=true
                "v"->reading=inCell && type!="inlineStr"
                "t"->reading=inCell && type=="inlineStr" && !phonetic
            }
        },{ch,off,len->if(reading)value.append(ch,off,len)},{tag->
            when(tag) {
                "v","t"->reading=false
                "rPh"->phonetic=false
                "c"->if(inCell){
                    inCell=false
                    if(column !in 0 until SheetRows.MAX_COLUMNS){
                        if(value.isNotBlank() || formula)out.clipped=true
                    }else if(!out.full && row<=SheetRows.MAX_ROWS){
                        val raw=value.toString()
                        val cell=when {
                            type=="e" || formula && raw.isBlank() -> null
                            type=="s" -> shared.getOrNull(raw.trim().toIntOrNull()?:-1)?.let{SheetCell(it)}
                            else -> SheetCell(raw,type.isEmpty() || type=="n")
                        }
                        if(cell==null || column in cells)out.check=true
                        cells[column]=cell?:SheetCell("[待核]")
                    }
                }
                "row"->{
                    if(row<=SheetRows.MAX_ROWS)out.row(cells)
                    inRow=false
                }
            }
        })
    }

    private fun columnIndex(ref:String):Int {
        val letters=ref.takeWhile{it in 'A'..'Z'||it in 'a'..'z'}
        if(letters.isEmpty()||letters.length>3)return SheetRows.MAX_COLUMNS
        return letters.fold(0){n,ch->n*26+(ch.uppercaseChar()-'A'+1)}-1
    }

    private fun readOds(data:ByteArray,out:SheetRows){
        var row=0
        var column=0
        var count=1
        var depth=0
        var paragraph=false
        val cells=mutableMapOf<Int,SheetCell>()
        val value=StringBuilder()
        xml(data,{tag,a->
            when(tag){
                "table"->{out.nextSheet();row=0}
                "table-row"->{row++;cells.clear();column=0}
                "table-cell","covered-table-cell"->{
                    require(depth==0){"表格存在嵌套单元格，请先展开"}
                    depth=1
                    count=a.getValue("table:number-columns-repeated")?.toIntOrNull()?.coerceIn(1,SheetRows.MAX_COLUMNS)?:1
                    value.clear()
                }
                "p"->if(depth>0){
                    if(value.isNotEmpty())value.append(' ')
                    paragraph=true
                }
            }
        },{ch,off,len->if(paragraph)value.append(ch,off,len)},{tag->
            when(tag){
                "p"->paragraph=false
                "table-cell","covered-table-cell"->{
                    if(value.isNotBlank()){
                        if(column+count>SheetRows.MAX_COLUMNS || row>SheetRows.MAX_ROWS)out.clipped=true
                        val cell=SheetCell(value.toString())
                        for(i in column until minOf(SheetRows.MAX_COLUMNS,column+count))cells[i]=cell
                    }
                    column=minOf(SheetRows.MAX_COLUMNS,column+count)
                    depth=0
                }
                "table-row"->if(row<=SheetRows.MAX_ROWS)out.row(cells)
            }
        })
    }
}
