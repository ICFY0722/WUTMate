package cn.wutmate.io

import cn.wutmate.domain.clock
import java.time.LocalDate
import kotlin.math.roundToInt

internal data class SheetCell(val value:String,val numeric:Boolean=false)
internal data class SheetData(val text:String,val clipped:Boolean,val check:Boolean)

/** Limit the expanded preview, not just the bytes stored in a shared string table.
 * Keep only complete rows, with the original column indices. */
internal class SheetRows(private val date1904:Boolean=false) {
    companion object {
        const val MAX_ROWS=1500
        const val MAX_COLUMNS=120
        const val MAX_CHARS=30_000
        private val titles=setOf("课程名","课程名称","课程","科目","考试科目","课程标题","课程中文名")
        private val timeColumns=setOf("开始","结束","开始时间","起始时间","上课时刻","上课开始时间","结束时间","下课时间","下课时刻","上课结束时间")
        private val spaces=Regex("""\s+|[*＊]""")
        private val lineBreaks=Regex("""[\t\r\n]+""")
    }

    private val output=StringBuilder()
    private var headers=emptyMap<Int,String>()
    var full=false
        private set
    var clipped=false
    var check=false

    fun nextSheet() {
        if(output.isNotEmpty())check=true
        headers=emptyMap()
    }

    fun row(cells:Map<Int,SheetCell>){
        if(full || cells.isEmpty())return
        val row=StringBuilder()
        val last=cells.keys.max()
        if(last>=MAX_COLUMNS)clipped=true
        for(i in 0..minOf(last,MAX_COLUMNS-1)) {
            if(i>0)row.append('\t')
            val c=cells[i]?:continue
            if(c.value.length>MAX_CHARS || row.length+c.value.length>MAX_CHARS){
                stop()
                return
            }
            val value=if(c.numeric)number(c.value,headers[i].orEmpty())else c.value
            row.append(value.replace(lineBreaks," "))
        }
        if(row.isBlank())return
        if(output.length+row.length+(if(output.isEmpty())0 else 1)>MAX_CHARS){
            stop()
            return
        }
        if(cells.values.any{!it.numeric && it.value.length<40 && it.value.replace(spaces,"") in titles}){
            headers=cells.mapValues{it.value.value.take(64).replace(spaces,"")}
        }
        if(output.isNotEmpty())output.append('\n')
        output.append(row)
    }

    private fun stop() {
        require(output.isNotEmpty()){"单行表格过长，请精简后导入"}
        clipped=true
        full=true
    }

    private fun number(raw:String,header:String):String {
        val num=raw.takeIf { it.length<=40 }?.toDoubleOrNull()?.takeIf {it.isFinite()}?:return raw
        val isTime=header in timeColumns
        val isDate=header.contains("日期") || header.contains("时间") || header=="开课日"
        // Identifiers, names and classroom numbers can look exactly like Excel day counts.
        if(header.isNotBlank() && !isTime && !isDate)return raw
        if((num>0 && num<1) || (isTime && num==0.0))return clock((num*1440).roundToInt())
        if(num !in 35064.0..73051.0)return raw
        val base=if(date1904)LocalDate.of(1904,1,1)else LocalDate.of(1899,12,30)
        val day=base.plusDays(num.toLong())
        if(day.year !in 2000..2099)return raw
        val minutes=((num%1)*1440).roundToInt()
        if(isTime)return if(num%1>0)clock(minutes)else raw
        return if(minutes==0)day.toString()else "$day "+clock(minutes)
    }

    fun result()=SheetData(output.toString(),clipped,clipped||check)
}
