package cn.wutmate.domain

import java.math.BigDecimal
import java.math.RoundingMode

// WHUT undergraduate rules, 校教字〔2026〕95号, articles 16, 25, 29 and 32.
// All intermediate sums retain decimal precision. Only displayed means are rounded.
private val pass=60.toBigDecimal()
private val hundred=100.toBigDecimal()
private val decimal=Regex("""[0-9]+(?:\.[0-9]+)?""")
private val levels=mapOf("优秀" to 95,"优" to 95,"良好" to 85,"良" to 85,
    "中等" to 75,"中" to 75,"及格" to 65,"及" to 65,"不及格" to 50,"不及" to 50,
    "合格" to 80,"通过" to 80,"不合格" to 50,"不通过" to 50,"未通过" to 50)
private fun String.number()=takeIf{decimal.matches(it)}?.toBigDecimalOrNull()
private fun BigDecimal.plain()=stripTrailingZeros().toPlainString()
private fun BigDecimal.two()=setScale(2,RoundingMode.HALF_UP).toPlainString()
private fun SchoolGrade.percent():BigDecimal?{
    val value=mark()?:return null
    return levels[value]?.toBigDecimal()?:value.removeSuffix(" 分").number()?.takeIf{it<=hundred}
}
private fun SchoolGrade.units()=cleanText(credit).removeSuffix("学分").trim().number()?.takeIf{it.signum()>0}
private fun SchoolGrade.phase()=when{
    "缓考" in retake->0
    "重修" in retake->2
    "补考" in retake || "重考" in retake->1
    else->0
}

internal data class GradeLine(
    val grade:SchoolGrade,val key:String,val score:BigDecimal?,val points:BigDecimal?,
    val units:BigDecimal?,val note:String
){
    val valid get()=score!=null && units!=null
    val passed get()=score!=null && score>=pass
    val pointText get()=points?.two()
    val percentText get()=score?.plain()
}

internal class GradeSummary(val rows:List<GradeLine>,firstPass:Boolean){
    private val selected=rows.filter{it.valid}.groupBy{it.key}.values.map{group->
        if(firstPass)group.firstOrNull{it.passed}?:group.maxBy{it.score!!}
        else group.maxWith(compareBy<GradeLine>{it.points}.thenBy{it.score})
    }
    fun includes(line:GradeLine)=selected.any{it===line}
    val counted=selected.size
    val excluded=rows.size-counted
    val passed=selected.count{it.passed}
    val failed=counted-passed
    private val denominator=selected.sumOf{it.units!!}
    val attempted=denominator.plain()
    val earned=selected.filter{it.passed}.sumOf{it.units!!}.plain()
    private fun average(value:(GradeLine)->BigDecimal):String?{
        if(denominator.signum()==0)return null
        return selected.sumOf{value(it)*it.units!!}.divide(denominator,2,RoundingMode.HALF_UP).toPlainString()
    }
    val gpa=average{it.points!!}
    val weighted=average{it.score!!}
}

internal class GradeReport(grades:List<SchoolGrade>){
    val terms=grades.map{it.term}.distinct().sortedDescending()
    private val rows:List<GradeLine>
    val overall:GradeSummary
    val repeated:Boolean
    init {
        // Resolve attempts in academic order even if the endpoint returns newest first.
        // Without a course code, only link an explicitly labelled retake to a
        // single matching course. Ordinary names can recur across semesters.
        val sorted=grades.sortedWith(compareBy<SchoolGrade>{it.termOrder.ifBlank{it.term}}.thenBy{it.phase()})
        val byName=mutableMapOf<Pair<String,String>,MutableSet<String>>()
        val passed=mutableSetOf<String>()
        val failedMakeup=mutableSetOf<String>()
        val seen=mutableSetOf<String>()
        rows=sorted.map{g->
            val units=g.units()
            val alias=g.name to units?.plain().orEmpty()
            val options=byName.getOrPut(alias){mutableSetOf()}
            val id=g.subject.ifBlank{g.code}
            val key=when{
                id.isNotBlank()->"code/$id"
                g.phase()>0 && options.size==1->options.single()
                else->"name/${g.term}/${g.name}/${alias.second}"
            }
            options+=key
            val raw=g.percent()
            val good=raw!=null && raw>=pass
            val makeup=g.phase()==1
            val resit=g.phase()==2 && key !in passed
            val score=if(good && makeup)pass else raw
            val points=when{
                score==null->null
                !good->BigDecimal.ZERO
                makeup || resit->BigDecimal.ONE
                else->score.movePointLeft(1)-5.toBigDecimal()
            }
            val note=when{
                g.mark()==null->"成绩待发布"
                raw==null->"成绩格式待核对"
                units==null->"学分待核对"
                !good->"未通过，未获得学分"
                makeup->"补考通过，按 60 分计"
                resit && key in failedMakeup->"补考未通过后重修，按 1.00 绩点计"
                resit && key !in seen->"缺少首次考核，重修绩点暂按 1.00 估算"
                resit->"首次未通过后重修，绩点暂按 1.00 估算"
                else->""
            }
            if(good)passed+=key
            if(raw!=null)seen+=key
            if(makeup && raw!=null && !good)failedMakeup+=key
            GradeLine(g,key,score,points,units,note)
        }
        overall=GradeSummary(rows,false)
        repeated=rows.count{it.valid}>overall.counted
    }

    fun summary(term:String?=null,firstPass:Boolean=false):GradeSummary{
        if(term==null && !firstPass)return overall
        return GradeSummary(if(term==null)rows else rows.filter{it.grade.term==term},firstPass)
    }
}
