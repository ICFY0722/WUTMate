package cn.wutmate.domain

import kotlinx.serialization.Serializable

@Serializable data class GradeUpdate(val at:Long,val entries:List<String>){
    val title get()="成绩更新 · ${entries.size} 项"
    fun preview()=entries.take(5).joinToString("\n")+
        if(entries.size>5)"\n还有 ${entries.size-5} 项，点按查看全部" else ""
}

private val placeholder=Regex(
    """[-—–_/.*…]+|N/?A|NULL|暂无(?:数据|成绩)?|无(?:成绩)?|(?:成绩)?(?:暂未|尚未|未|待|暂不)(?:发布|公布|录入|出分|出|评定|公示|上报|同步|审核|开放|查询|定)|(?:审核|评定|录入)中|保密|不显示|未出成绩""",
    RegexOption.IGNORE_CASE
)
private val points=Regex("""\d{1,3}(?:\.\d+)?分?""")
internal fun SchoolGrade.mark():String?{
    val value=cleanText(result).replace(Regex("""\s+"""),"")
    if(value.isEmpty() || placeholder.matches(value) || value=="-1")return null
    if(!points.matches(value))return value.displayField()
    val number=value.removeSuffix("分").toBigDecimal().stripTrailingZeros().toPlainString()
    return "$number 分"
}

private fun SchoolGrade.matchesGrade(other:SchoolGrade):Boolean{
    if(term!=other.term)return false
    if(code.isNotBlank() && other.code.isNotBlank())return code==other.code && retake==other.retake
    // The previous app version stored only a name, term and human-readable result.
    return name==other.name && (retake==other.retake || code.isEmpty() && retake.isEmpty())
}

private data class PublishedGrade(val grade:SchoolGrade,val score:String)
private fun List<SchoolGrade>.published()=mapNotNull{g->g.mark()?.let{PublishedGrade(g,it)}}
    .distinctBy{listOf(it.grade.term,it.grade.code.ifBlank{it.grade.name},it.grade.retake,it.score)}

// Grades span all semesters. Compare successful, complete grade queries only.
// A transient omission or an unpublished placeholder cannot erase a known mark.
internal fun AcademicSnapshot.recordGrades(old:AcademicSnapshot):AcademicSnapshot{
    if(!linked || expired || old.owner!=owner || attempt<=0 || gradeTime!=attempt || old.gradeTime<=0)return this
    val previous=(old.grades+old.retainedGrades).published().toMutableList()
    val incoming=grades.published().toMutableList()
    // Match exact rows before legacy names so a new retake cannot consume the original.
    for(strict in listOf(true,false)){
        incoming.removeAll{row->
            val match=previous.firstOrNull{p->
                p.score==row.score && p.grade.matchesGrade(row.grade) &&
                    (!strict || p.grade.code==row.grade.code && p.grade.retake==row.grade.retake)
            }
            match!=null && previous.remove(match)
        }
    }
    val entries=incoming.map{row->
        val grade=row.grade
        val prior=previous.singleOrNull{it.grade.matchesGrade(grade)}
            ?.takeIf{p->incoming.count{p.grade.matchesGrade(it.grade)}==1}
        if(prior!=null)previous.remove(prior)
        val label=if(prior==null)row.score else "更正 ${prior.score} → ${row.score}"
        val info=listOf(grade.retake,grade.term).filter{it.isNotBlank()}.joinToString(" · "){it.displayField()}
        grade.name.displayField()+"  "+label+if(info.isEmpty())"" else " · $info"
    }
    val history=if(entries.isEmpty())old.gradeHistory else buildList{
        add(GradeUpdate(attempt,entries))
        var remaining=1200-entries.size
        for(batch in old.gradeHistory.take(11)){
            remaining-=batch.entries.size
            if(remaining<0)break
            add(batch)
        }
    }
    return copy(retainedGrades=previous.take(1200).map{it.grade},gradeHistory=history)
}
