package cn.wutmate.domain

import kotlin.math.abs

/** Text from the local recognizer; coordinates are in pixels of the rendered page. */
internal data class TimetableWord(val left:Int,val right:Int,val y:Int,val text:String) {
    val x get()=(left+right)/2
}

/** Preserve empty weekday columns in timetable images. Never infer a duration from cell height. */
internal object TimetableGrid {
    private data class Grid(val centres:List<Int>,val stride:Int) {
        /** Index zero holds labels to the left of the first weekday. */
        fun index(word:TimetableWord):Int {
            if(word.x<centres.first()-stride*.5)return 0
            val i=centres.indices.minBy {abs(centres[it]-word.x)}
            if(abs(centres[i]-word.x)>.48*stride || word.right-word.left>1.28*stride)return -1
            return i+1
        }
    }

    private fun header(row:List<TimetableWord>):Grid? {
        val days=row.filter {CourseNotation.dayPattern.matches(cleanText(it.text))}
        if(days.size !in 3..7)return null
        val n=days.map {CourseNotation.weekday(it.text)}
        if(n.zipWithNext().any{(a,b)->b!=a%7+1})return null
        val centres=days.map{it.x}
        val gaps=centres.zipWithNext{a,b->b-a}
        val stride=gaps.sorted()[gaps.size/2]
        if(stride<=0 || gaps.any{abs(it-stride)>stride*.22})return null
        return Grid(centres,stride)
    }

    fun render(input:List<List<TimetableWord>>):String {
        val rows=input.filter {it.isNotEmpty()}.map {it.sortedBy(TimetableWord::left)}
        val output=mutableListOf<String>()
        fun plain(row:List<TimetableWord>)=row.joinToString("\t"){it.text}
        var i=0
        while(i<rows.size) {
            val row=rows[i++]
            val grid=header(row)
            if(grid==null) {output+=plain(row);continue}
            val labels=List(grid.centres.size+1){mutableListOf<String>()}
            for(word in row)labels[grid.index(word).coerceAtLeast(0)]+=word.text
            output+=labels.joinToString("\t"){it.joinToString(" ")}
            val start=i
            while(i<rows.size && header(rows[i])==null)i++
            val body=rows.subList(start,i)
            val anchors=body.mapIndexedNotNull { index,words->
                val lead=words.first()
                val text=cleanText(lead.text)
                if(grid.index(lead)==0 && !text.matches(Regex("""\d+""")) && CourseNotation.periodLabel(text))
                    index to lead.y else null
            }
            // Only group multiple text lines when at least two explicit period labels define row spacing.
            val bands=anchors.zipWithNext{a,b->b.second-a.second}.filter{it>0}
            val half=(bands.minOrNull()?:0)*.46
            val grouped=sortedMapOf<Int,MutableList<TimetableWord>>()
            for((index,words) in body.withIndex()) {
                val nearest=anchors.minByOrNull { abs(it.second-words.first().y) }
                val key=if(nearest!=null && abs(nearest.second-words.first().y)<=half &&
                    words.all{grid.index(it)>=0})nearest.first else index
                grouped.getOrPut(key){mutableListOf()}+=words
            }
            for(words in grouped.values) {
                val columns=List(grid.centres.size+1){mutableListOf<String>()}
                if(words.any{grid.index(it)<0}) {
                    // Cross-column or off-grid text must remain visible and unassigned.
                    output+="[待核] "+words.joinToString(" "){it.text}
                    continue
                }
                for(word in words)columns[grid.index(word)]+=word.text
                output+=columns.joinToString("\t"){it.joinToString(" ")}
            }
        }
        return output.joinToString("\n")
    }
}
