package cn.wutmate.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import cn.wutmate.domain.*

@Composable private fun Totals(summary:GradeSummary){
    val metrics=listOf("平均绩点" to summary.gpa,"加权平均分" to summary.weighted,"已修学分" to summary.earned)
    BoxWithConstraints(Modifier.fillMaxWidth()){
        if(largeText || maxWidth<288.dp){
            Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
                for((label,value) in metrics){
                    Row(Modifier.fillMaxWidth().semantics(mergeDescendants=true){},verticalAlignment=Alignment.CenterVertically){
                        Body(label,Modifier.weight(1f))
                        Title(value?:"—",color=colors.primary)
                    }
                }
            }
        }else Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)){
            for((label,value) in metrics){
                Column(Modifier.weight(1f).semantics(mergeDescendants=true){},verticalArrangement=Arrangement.spacedBy(4.dp)){
                    Note(label)
                    Title(value?:"—",color=colors.primary)
                }
            }
        }
    }
}

internal fun LazyListScope.gradeSections(report:GradeReport,summary:GradeSummary,selected:String?,
    firstPass:Boolean,choose:(String?)->Unit,policy:(Boolean)->Unit){
    item{
        Sheet{
            var explain by remember{mutableStateOf(false)}
            Wrap{
                Choice("全部学期",selected==null){choose(null)}
                for(term in report.terms)Choice(term.ifBlank{"学期未标明"},selected==term){choose(term)}
            }
            if(report.repeated){
                Note("同一课程多次考核时")
                Wrap{
                    Choice("成绩单 · 最高绩点",!firstPass){policy(false)}
                    Choice("评优 · 首次合格",firstPass){policy(true)}
                }
            }
            Spacer(Modifier.height(12.dp))
            Totals(summary)
            Spacer(Modifier.height(12.dp))
            Div()
            Spacer(Modifier.height(10.dp))
            Body("计入 ${summary.counted} 门，${summary.attempted} 学分 · 已通过 ${summary.passed} 门")
            if(summary.failed>0)Note("${summary.failed} 门未通过，按 0 绩点计，不获得学分。",color=colors.tertiary)
            if(summary.excluded>0)Note("${summary.excluded} 条未计入，原因见课程明细。")
            if(summary.counted==0)Note("暂无可计算的成绩和学分。")
            Note("按学校五分制估算，以教务成绩单为准。")
            LinkButton(if(explain)"收起说明" else "计算说明"){explain=!explain}
            if(explain){
                Body("平均绩点和平均分都按课程学分加权。百分制满 60 分时，绩点为分数除以 10 再减 5。已修学分只累计通过的课程。")
                Note("优、良、中、及格、不及格分别折算为 95、85、75、65、50 分。合格与不合格分别为 80、50 分。")
                Note("补考通过按 60 分计。补考未过后重修通过按 1.00 绩点计，平均分用实际成绩。重修缺少原始记录时暂按 1.00 估算。")
                Note("单学期只取该学期的记录。全部学期对同一课程去重，不能直接相加。课程编号或重修标记缺失时，请对照学校记录核实。推免评优还需核对学院规定。")
                Note("依据《武汉理工大学普通全日制本科学生学籍管理规定》校教字〔2026〕95 号，第十六、二十五、二十九、三十二条。")
            }
        }
    }
    item{Heading("课程明细 · ${summary.rows.size} 条")}
    items(summary.rows.asReversed()){line->
        val g=line.grade
        val included=summary.includes(line)
        Sheet{
            Lead(g.name)
            Title(g.result,color=colors.primary)
            Note(listOf(g.term,g.retake,g.kind,if(g.credit.isBlank())"" else "${g.credit} 学分").filter{it.isNotBlank()}.joinToString(" · "))
            if(line.points!=null)Body("绩点 ${line.pointText}  ·  百分制 ${line.percentText} 分")
            if(!included){
                val reason=if(line.valid)"同一课程已按所选规则计入其他记录" else line.note
                Note("未计入 · $reason",color=colors.tertiary)
            }else if(line.note.isNotEmpty())Note(line.note,color=colors.tertiary)
        }
    }
}
