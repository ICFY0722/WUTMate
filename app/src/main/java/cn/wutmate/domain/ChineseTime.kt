package cn.wutmate.domain

import java.time.LocalDate
import java.text.Normalizer

data class ParsedTime(val at:Long=0,val evidence:String="",val day:Long=0,val uncertain:Boolean=false)
fun cleanText(text:String)=visibleText(Normalizer.normalize(text,Normalizer.Form.NFKC))
fun visibleText(text:String)=text
    .replace(Regex("[\\u200B-\\u200F\\u202A-\\u202E\\uFEFF\\u0000]"),"").replace(Regex("[\\t \\u00a0]+")," ")
    .replace(Regex("\\r\\n?"),"\n").replace(Regex("\\n{3,}"),"\n\n").trim()
fun chineseNumber(s:String):Int? {
    s.toIntOrNull()?.let{return it}
    val t=s.replace('两','二').replace('〇','零')
    val digits="零一二三四五六七八九"
    if(t.length==1 && t[0] in digits)return digits.indexOf(t[0])
    val ix=t.indexOf('十')
    if(ix<0||t.length>3)return null
    val a=if(ix==0)1 else digits.indexOf(t[0])
    val b=if(ix==t.lastIndex)0 else digits.indexOf(t.last())
    return if(a in 1..9&&b>=0)a*10+b else null
}
internal val dateRx=Regex("""(?<!\d)(?:(20\d{2})[年./-])?(\d{1,2})[月./-](\d{1,2})(?:日|号)?(?!\d)|大后天|后天|明天|今天|今晚|今早|今晨|明晚|明早|明日|今日|次日|(?:本|这|下下|下)?(?:周|星期|礼拜)[一二三四五六天日1-7]""")
private val hourRx=Regex("""(?<!\d)(凌晨|早上|上午|中午|下午|傍晚|晚上|晚间|晚|早)?\s*(\d{1,2}|[一二两三四五六七八九十零]{1,3})(?:[:：](\d{1,2})(?!\d)|[点时](半|一刻|三刻|\d{1,2}|[一二三四五六七八九十零]{1,3})?分?)""")
fun readDay(raw:String,at:Long):Long? {
    val base=today(at)
    val g=dateRx.find(cleanText(raw))?:return null
    val p=g.value
    if(g.groupValues[2].isNotEmpty()) {
        val year=g.groupValues[1].toIntOrNull()?:date(base).year
        val found=runCatching { LocalDate.of(year,g.groupValues[2].toInt(),g.groupValues[3].toInt()) }.getOrNull()?:return null
        return if(g.groupValues[1].isBlank() && date(base).monthValue==12 && found.monthValue==1) found.plusYears(1).toEpochDay()else found.toEpochDay()
    }
    return when(p) {
        "大后天"->base+3
        "后天"->base+2
        "明天","明日","明晚","明早","次日"->base+1
        "今天","今早","今日","今晨","今晚"->base
        else->{
            val last=p.last()
            val w=last.digitToIntOrNull()?:if(last=='天')7 else "一二三四五六日".indexOf(last)+1
            val week=when { p.startsWith("下下")->2;p.startsWith("下")->1;else->0 }
            monday(base)+week*7+w-1
        }
    }
}
// OCR often wraps "上午十\n点" or "20:\n30". Only join inside a clock expression.
private val clockLine=Regex("""(?<=[0-9一二两三四五六七八九十零]) *\n *(?=[点时:：])|(?<=[0-9][:：]) *\n *(?=\d{2}(?!\d))|(?<=上午|下午|凌晨|中午|晚上|傍晚) *\n *(?=(?:\d{1,2}|[一二两三四五六七八九十零]{1,3})[:：点时])""")
internal fun normalizeClockLines(text:String)=text.replace(clockLine,"")
fun parseMoment(raw:String,at:Long):ParsedTime {
    val text=normalizeClockLines(cleanText(raw))
    val correction=Regex("延期至|延期到|延长至|推迟至|改为|调整至|更正为|顺延至|延至|调整为|改到|改至|更改为").findAll(text).lastOrNull()
    val chosen=if(correction!=null && dateRx.containsMatchIn(text.substring(correction.range.last+1)))text.substring(correction.range.last+1) else text
    val matches=dateRx.findAll(chosen).toList()
    if(matches.isEmpty())return ParsedTime()
    if(matches.size>1) {
        // Multiple dates are only safe when exactly one is explicitly designated as the deadline.
        val deadlines=matches.filter { m->
            val prefix=chosen.substring((m.range.first-10).coerceAtLeast(0),m.range.first)
            prefix.contains(Regex("""(?:截止|最迟|截至)(?:时间|日期|提交|为|至|到|[:\s]){0,4}$"""))
        }
        if(deadlines.size==1) {
            val first=deadlines.single()
            val next=matches.firstOrNull { it.range.first>first.range.first }
            val segment=chosen.substring(first.range.first,next?.range?.first?:chosen.length)
            // A choice e.g. “截止今天 18:00 或明天 18:00” still needs a person.
            if(!segment.trimEnd().endsWith("或") && !segment.trimEnd().endsWith("或者")) {
                val parsed=parseMoment(segment.split('。','；','\n').first(),at)
                if(parsed.at>0)return parsed
            }
        }
        return ParsedTime(evidence=matches.take(4).joinToString("、"){it.value},uncertain=true)
    }
    val m=matches.first()
    val d=readDay(m.value,at)?:return ParsedTime(evidence=m.value,uncertain=true)
    val rest=chosen.substring(m.range.last+1).take(28).split('。','；','\n',';','！').first()
    val times=hourRx.findAll(rest).toList()
    if(times.size!=1)return ParsedTime(evidence=m.value,day=d,uncertain=true)
    val tm=times.first()
    if(tm.range.first>10 || rest.substring(0,tm.range.first).contains(Regex("[，,]|\\d{2}")))return ParsedTime(evidence=m.value,day=d,uncertain=true)
    val evidence=m.value+rest.substring(0,tm.range.last+1)
    val result=ParsedTime(evidence=evidence,day=d,uncertain=true)
    var h=chineseNumber(tm.groupValues[2])?:return result
    val minute=when(val n=tm.groupValues[3].ifBlank {tm.groupValues[4]}) {
        ""->0;"半"->30;"一刻"->15;"三刻"->45;else->chineseNumber(n)?:return result
    }
    val part=tm.groupValues[1].ifEmpty { if(m.value.endsWith("晚"))"晚" else if(m.value.endsWith("早"))"早" else "" }
    if(h !in 0..24 || minute !in 0..59 || (h==24&&minute!=0)) return result
    if(part in listOf("晚","晚上","晚间","下午","傍晚") && h in 1..11)h+=12
    if(part=="中午" && h in 1..3)h+=12
    if(part=="凌晨" && h==12)h=0
    if((part in listOf("早","早上","凌晨","上午") && h>12) || (part=="晚上" && h==12))return result
    if(part.isBlank() && tm.groupValues[3].isBlank() && h in 1..11)return result
    if(Regex("暂定|预计|可能|左右|待定|大约|另行通知|待通知|尚未确定").containsMatchIn(chosen))return result
    return ParsedTime(time(d,h*60+minute),evidence,d)
}

fun redactText(text:String,p:Profile?=null):String {
    var result=text.replace(Regex("""(?i)[\w.+-]+@[\w.-]+\.[a-z]{2,}"""),"[邮箱]")
        .replace(Regex("""(?i)https?://[^\s]+"""),"[链接]")
        .replace(Regex("""(?i)(?:sk-|bearer\s+|api[_ -]?key[:= ]+)[\w.-]{5,}"""),"[密钥]")
        .replace(Regex("""(?<!\d)\d{6,}[xX]?(?!\d)"""),"[号码]")
        .replace(Regex("""(?i)(验证码|密码|口令|动态码)[\s为:：]*[A-Za-z0-9-]+"""),"[敏感内容]")
    p?.let { profile->
        (listOf(profile.nickname,profile.group,profile.school,profile.campus)+profile.people.words()).filter { it.length>=2 }.forEach { result=result.replace(it,"[个人信息]") }
    }
    return result
}
