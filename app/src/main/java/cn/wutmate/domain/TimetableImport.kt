package cn.wutmate.domain

import kotlinx.serialization.Serializable

@Serializable
data class Suggestion(val raw:String,val name:String="",val dateText:String="",val weekday:Int=0,val weeks:String="",
                      val start:String="",val end:String="",val first:Int=0,val last:Int=0,val location:String="",val teacher:String="",
                      val campus:String="",val exam:Boolean=false,val parity:Int=0,val accepted:Boolean=false,val id:String=newId(),
                      val caution:String="") {
    fun candidate(term:Term):Course? {
        if(name.isBlank() || name.contains("[待核]")||name.length>200)return null
        val date=if(dateText.isNotBlank())parseDay(dateText)?:return null else 0L
        val weekSet=if(date>0)emptyList()else parseWeeks(weeks,term.weeks,parity)?:return null
        if(date==0L && weekday !in 1..7)return null
        val a=if(first>0)term.slots.getOrNull(first-1)?.start else parseClock(start)
        val b=if(last>0)term.slots.getOrNull(last-1)?.end else parseClock(end)
        if(a==null||b==null)return null
        return Course(id=id,name=name.trim(),place=location.trim(),teacher=teacher.trim(),campus=campus.trim(),start=a,end=b,
            fromSlot=first,toSlot=last,weekday=if(date>0)cn.wutmate.domain.weekday(date)else weekday,onDay=date,weeks=weekSet,
            color=name.hashCode().mod(8),exam=exam).takeIf { it.valid(term) }
    }
    fun missing(t:Term):String=buildList {
        if(name.isBlank() || name.length>200 || name.contains("[待核]"))add("课程名")
        if(dateText.isBlank()){
            if(t.monday==0L)add("学期首周")
            if(weekday !in 1..7)add("星期")
            if(parseWeeks(weeks,t.weeks,parity)==null)add("周次")
            if(exam)add("考试日期")
        }else if(parseDay(dateText)==null)add("日期")
        if(first==0 && (parseClock(start)==null||parseClock(end)==null))add("上下课时间")
        if(first>0 && (first !in 1..t.slots.size||last !in first..t.slots.size))add("节次")
    }.joinToString("、").ifEmpty{"请核对日期和时段"}
}

data class TimetablePreview(val rows:List<Suggestion>,val truncated:Boolean)

object TimetableImport {
    private val titles=setOf("课程","课程名称","课程名","科目","考试科目","课程标题","课程中文名")
    private val location=Regex("""(?:鉴[一二三四五六七八九0-9]|博学|博主|新[一二三四五]|主楼|南湖新教|教[一二三四五]|[A-Z])(?:教|楼|区)?[- ]?[A-Z]?\d{3,4}(?:室)?""")
    private val label=Regex("""(?:任课教师|授课教师|主讲教师|老师|教师)\s*[:：]\s*([^\s,;|]+)""")
    private val breaks=Regex("""[\s|,;]|第?\d{1,2}[-~至—–]\d{1,2}[节周]|周[一二三四五六日]|星期[一二三四五六日]|20\d{2}-""")
    private val multiSpace=Regex(" {2,}")
    private val cleanHeader=Regex("""\s+|[*＊]""")

    fun parse(input:String,term:Term):List<Suggestion> = preview(input,term).rows

    fun preview(input:String,term:Term,manual:Boolean=false):TimetablePreview {
        val results=mutableListOf<Suggestion>()
        var header=emptyList<String>()
        var grid=emptyMap<Int,Int>()
        var delimiter:Char?=null
        var truncated=false
        var lines=0
        for(original in input.lineSequence()) {
            val line=original.removePrefix("\uFEFF").trimEnd(' ')
            if(line.isBlank())continue
            if(++lines>600 || results.size>=180){truncated=true;break}
            val delimiterHere=when {
                '\t' in line->'\t'
                '|' in line->'|'
                ',' in line->','
                '，' in line && (delimiter=='，'||titles.any{it in line})->'，'
                else->null
            }
            val split=when(delimiterHere) {
                '\t','|'->line.split(delimiterHere)
                ',','，'->csv(line,delimiterHere)
                else->line.split(multiSpace)
            }
            val cells=split.map{cleanText(it)}
            val keys=cells.map{it.replace(cleanHeader,"")}
            val days=keys.mapIndexedNotNull { i,c->
                if(CourseNotation.dayPattern.matches(c))i to CourseNotation.weekday(c) else null
            }.toMap()
            when {
                days.values.distinct().size>=3->{
                    grid=days;header=emptyList();delimiter=delimiterHere
                }
                keys.any{it in titles} && cells.size>=2->{
                    header=keys;grid=emptyMap();delimiter=delimiterHere
                }
                grid.isNotEmpty() && cells.size>=2 && delimiter==delimiterHere->{
                    val leading=cells.take(grid.keys.min())
                    val period=leading.firstOrNull { it.length<=22 && CourseNotation.periodLabel(it) }.orEmpty()
                    val before=results.size
                    for((index,day) in grid) {
                        val text=cells.getOrNull(index)?:continue
                        if(text.isBlank()||text in setOf("-","无","/"))continue
                        if(results.size>=180){truncated=true;break}
                        results+=suggest(text,term,emptyMap(),day,period,manual=true)
                    }
                    if(results.size==before && leading.none(CourseNotation::periodLabel)){
                        results+=suggest(line,term,emptyMap(),manual=true)
                    }
                }
                header.isNotEmpty() && delimiter==delimiterHere->{
                    val labels=header.filter(String::isNotEmpty)
                    val mismatch=cells.size!=header.size||labels.distinct().size!=labels.size||
                        (delimiter in listOf(',', '，') && line.count{it=='"'}%2!=0)
                    results+=suggest(line,term,header.zip(cells).toMap(),manual=manual,
                        warning=if(mismatch)"表头与数据列可能不匹配，请逐项检查。"else "")
                }
                else->results+=suggest(line,term,emptyMap(),manual=true)
            }
        }
        return TimetablePreview(results,truncated)
    }

    private fun suggest(raw:String,term:Term,cols:Map<String,String>,day:Int=0,period:String="",
                        manual:Boolean,warning:String=""):Suggestion {
        val clean=cleanText(raw)
        fun cell(vararg labels:String)=labels.firstNotNullOfOrNull{cols[it]?.takeIf(String::isNotBlank)}.orEmpty()
        val notes=mutableListOf<String>()
        if(warning.isNotBlank())notes+=warning
        if("[待核]" in raw)notes+="部分文字识别把握较低。"
        val combined=cell("上课时间","上课时间地点","上课时间及地点","时间地点","时间","考试时间","日期时间")
        val schedule=if(cols.isEmpty())clean else combined
        val dayStr=cell("星期","上课星期","星期几","周几","上课日","上课星期几")
        val dayNum=if(day>0)day else CourseNotation.weekday(dayStr.ifBlank{schedule})
        if(CourseNotation.dayPattern.findAll(schedule).take(2).count()>1)notes+="含有多个星期，请分别录入。"
        val week=cell("周次","上课周次","教学周","周数","上课周","周","起止周","周次范围")
        val parityTag=cell("单双周","周类型","单双")
        val (weekValue,parity)=CourseNotation.schedule(week.ifBlank{schedule},week.isNotBlank(),parityTag)
        val dateStr=cell("日期","上课日期","考试日期","指定日期","开课日期")
        val iso=CourseNotation.dateIn(dateStr.ifBlank{schedule})
        if(dateStr.isNotBlank()&&iso.isBlank())notes+="日期未能识别。"
        if(iso.isNotBlank() && dayNum in 1..7 && parseDay(iso)?.let{weekday(it)!=dayNum}==true)
            notes+="日期和星期不一致。"
        if(iso.isNotBlank() && weekValue.isNotBlank())notes+="同时有日期和周次，请确认是否为单次日程。"
        val times=CourseNotation.clocks.findAll(schedule).map{it.value}.take(3).toList()
        val begin=cell("开始时间","起始时间","开始","上课时刻","上课开始时间")
        val finish=cell("结束时间","下课时间","结束","下课时刻","上课结束时间")
        val start=begin.ifBlank{times.firstOrNull().orEmpty()}
        val end=finish.ifBlank{times.getOrNull(1).orEmpty()}
        if(times.size>2 || CourseNotation.datePattern.findAll(schedule).take(2).count()>1)
            notes+="包含多组时段，请拆开核对。"
        val section=cell("节次","节数","节次范围","上课节次","起止节次","课节").ifBlank{period}
        val range=CourseNotation.periods(section.ifBlank{schedule},section.isNotBlank())
        val from=cell("开始节次","起始节","开始节","起始节次")
        val to=cell("结束节次","结束节")
        val first=from.toIntOrNull()?:range?.first?:0
        val last=to.toIntOrNull()?:range?.second?:first
        if(section.isNotBlank()&&range==null)notes+="未识别连续节次，请手动校对。"
        if(from.isNotBlank()!=to.isNotBlank()||from.isNotBlank()&&
            (from.toIntOrNull()==null || to.toIntOrNull()==null))notes+="起止节次不完整。"
        if(first>0 && ((start.isNotBlank() && parseClock(start)!=term.slots.getOrNull(first-1)?.start) ||
                    (end.isNotBlank() && parseClock(end)!=term.slots.getOrNull(last-1)?.end)))
            notes+="节次与表中时刻不符，当前按学期节次预览。"
        val name=cell(*titles.toTypedArray()).ifEmpty {
            if(cols.isNotEmpty())"" else clean.split(breaks,limit=2).first().trim('《','》')
                .takeIf { it.any(Char::isLetter)&&it.length in 2..70 }.orEmpty()
        }
        val room=cell("教室","上课教室","上课地点","地点","考场","场地","教室名称","上课场地")
            .ifBlank{location.find(schedule)?.value.orEmpty()}
        val teacher=cell("教师","教师姓名","老师","任课教师","授课教师","主讲教师","监考教师","任课教师姓名")
            .ifBlank{label.find(schedule)?.groupValues?.get(1).orEmpty()}
        val exam="考试科目" in cols || cell("类型","日程类型","课程类型").contains("考试")||
            (cols.isEmpty() && clean.contains("考试"))
        val obj=Suggestion(raw.take(600),name,iso,dayNum,weekValue,start,end,first,last,room,
            teacher,cell("校区","上课校区","校区名称"),exam,parity,caution=notes.joinToString(""))
        return obj.copy(accepted=!manual && notes.isEmpty() && cols.isNotEmpty() && obj.candidate(term)!=null)
    }

    private fun csv(line:String,delimiter:Char):List<String> {
        val cells=mutableListOf<String>()
        val value=StringBuilder()
        var quoted=false
        var i=0
        while(i<line.length) {
            val c=line[i++]
            when {
                c=='"' && quoted && line.getOrNull(i)=='"'->{value.append('"');i++}
                c=='"'->quoted=!quoted
                c==delimiter&&!quoted->{cells+=value.toString();value.clear()}
                else->value.append(c)
            }
        }
        return cells+value.toString()
    }
}
fun Course.sameMeeting(other:Course)=name==other.name && exam==other.exam && onDay==other.onDay && (onDay>0 || (weekday==other.weekday&&weeks.toSet()==other.weeks.toSet())) &&
    start==other.start && end==other.end && place==other.place
