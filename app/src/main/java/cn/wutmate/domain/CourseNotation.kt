package cn.wutmate.domain

/** Parse explicit fragments only. A missing week or time must never become a default meeting. */
internal object CourseNotation {
    val dayPattern=Regex("""(?:周|星期|礼拜)\s*([一二三四五六日天1-7])(?!\d)""")
    val clocks=Regex("""(?<!\d)(\d{1,2}[:：]\d{2})(?!\d)""")
    val datePattern=Regex("""(?<!\d)(20\d\d)[年./-](\d{1,2})[月./-](\d{1,2})日?(?!\d)""")
    private val span=Regex("""(?<![\d:])第?\s*(\d{1,2}(?:\s*[-~至—–、,]\s*\d{1,2}){0,23})\s*节""")
    private val slashRange=Regex("""(\d{1,2})\s*[-~至—–]\s*(\d{1,2})""")
    private val weeks=Regex("""(?<![\d:-])(?:第\s*)?(\d{1,2}(?:\s*[-~至—–、,]\s*\d{1,2}){0,51})\s*(?:[单双]\s*)?周(?![一二三四五六日天])""")
    private val parityTag=Regex("""\(([单双])(?:周)?\)|([单双])周|周([单双])""")
    private val plainPeriod=Regex("""\d{1,2}(?:\s*[-~至—–、,]\s*\d{1,2}){0,23}""")

    fun weekday(value:String):Int {
        val n=dayPattern.find(value)?.groupValues?.get(1)?:value.trim()
        return when(n){
            "天"->7
            else->n.toIntOrNull()?.takeIf{it in 1..7}?:weekdayNames.indexOf(n)+1
        }
    }

    fun dateIn(value:String):String {
        val parts=datePattern.find(value)?.groupValues?:return ""
        return parts[1]+"-"+parts[2].padStart(2,'0')+"-"+parts[3].padStart(2,'0')
    }

    /** Week ranges such as 第1-4周、6-8周 and 1-15周(单). Mixed parity requires correction. */
    fun schedule(value:String,explicit:Boolean,tag:String):Pair<String,Int> {
        val all=parityTag.findAll("$value $tag").map {if("单" in it.value)1 else 2}.toMutableSet()
        if(tag in listOf("单","双"))all+=if(tag=="单")1 else 2
        if(all.size>1)return "" to 0
        val parity=all.singleOrNull()?:0
        val text=if(explicit) value.replace(parityTag,"").replace(Regex("[第周()]"),"")
            .trim().removeSuffix("单").removeSuffix("双")
        else weeks.findAll(value).joinToString(","){it.groupValues[1]}
        return text.trim() to parity
    }

    fun periodLabel(value:String)=span.containsMatchIn(value)||plainPeriod.matches(value.removePrefix("第"))

    /** 1,2 is one continuous class, but 1,3 must not create an extra second period. */
    fun periods(value:String,explicit:Boolean):Pair<Int,Int>? {
        val matches=span.findAll(value).take(2).toList()
        if(matches.size>1)return null
        val digits=matches.singleOrNull()?.groupValues?.get(1)
            ?:value.removePrefix("第").trim().takeIf{explicit && plainPeriod.matches(it)}?:return null
        val range=slashRange.matchEntire(digits)
        if(range!=null)return range.groupValues[1].toInt() to range.groupValues[2].toInt()
        val items=digits.split(',', '、').map{it.trim().toIntOrNull()?:return null}
        if(!items.zipWithNext().all{(a,b)->b==a+1})return null
        return items.first() to items.last()
    }
}
