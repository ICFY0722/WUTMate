package cn.wutmate.domain

import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import java.net.URI
import java.time.LocalDate
import kotlin.math.abs

fun Origin.stamp()=if(dateOnly)date(today(at)).toString()+"（仅日期）" else timestamp(at)
enum class PageFormat(val rows:String) {
    SCHOOL(".doclist_content_list li"), NEWS("ul.newslist > li"), COLLEGE("ul.list1 > li,ul.picture2 > li"),
    TEACHING("ul.news-items > li"), STUDENT(".txtlist .box"), YOUTH(".cyxz li"),
    OFFICE("ul.art-list > li"), LOGISTICS(".newsList88 li"), HOUSING(".wzlist01 li"),
    NETWORK("ul.post-list > li"), ARTICLE_LIST(".art_list li"), FINANCE("ul.normal_list li"),
    SECURITY("ul.postlist li"), EXCHANGE(".text_list .text_row"), GRADUATE("a.article-table-row[href]"),
    PORTAL("a[href]")
}
enum class CampusGroup(val label:String) {
    GENERAL("学校与新闻"), COLLEGE("人工智能学院"), STUDY("教学与学工"), ADVANCED("升学与交流"), LIFE("校园服务"), INTRANET("综合信息网")
}
data class CampusPage(val id:String,val title:String,val url:String,val format:PageFormat,
    val group:CampusGroup=CampusGroup.GENERAL) {
    val localOnly get()=group==CampusGroup.INTRANET
    val plain get()=url.startsWith("http://")
    val host:String=URI(url).host
    fun feed()=Feed("web:$id",title,"web",url=url)
    fun at(d:Data)=d.feeds.firstOrNull{it.id=="web:$id"}?:feed()
}

/** Addresses come from school directories. Never follow arbitrary links, redirects or login forms. */
val campusPages=buildList {
    fun addList(id:String, title:String, host:String, path:String, format:PageFormat, group:CampusGroup) {
        val scheme=if(group==CampusGroup.GENERAL || group==CampusGroup.COLLEGE)"https" else "http"
        add(CampusPage(id,title,"$scheme://$host.whut.edu.cn/$path",format,group))
    }
    fun news(id:String,title:String,path:String)=addList(id,"新闻经纬 · $title","news",path,PageFormat.NEWS,CampusGroup.GENERAL)
    fun college(id:String,title:String,path:String)=addList(id,"人工智能学院 · $title","ai",path,PageFormat.COLLEGE,CampusGroup.COLLEGE)
    fun study(id:String,title:String,host:String,path:String,format:PageFormat)=addList(id,title,host,path,format,CampusGroup.STUDY)
    fun advanced(id:String,title:String,host:String,path:String,format:PageFormat)=addList(id,title,host,path,format,CampusGroup.ADVANCED)
    fun life(id:String,title:String,host:String,path:String,format:PageFormat)=addList(id,title,host,path,format,CampusGroup.LIFE)
    addList("announcements","学校通知公告","www","tongzhigonggao/",PageFormat.SCHOOL,CampusGroup.GENERAL)
    addList("school","学校动态","www","xxdt/",PageFormat.SCHOOL,CampusGroup.GENERAL)
    college("undergraduate","本科教学","bksjy/tzgg/")
    college("student","学生工作","xsgz/tzgg/")
    news("news","通知公告","tzgg/")
    news("academic","学术动态","xsdt/")
    news("life","校园生活","xysh/")
    news("focus","理工资讯","lgzx/")
    news("events","综合新闻","zhxw/")
    addList("science","学校科研动态","www","kexueyanjiu/kydt/",PageFormat.SCHOOL,CampusGroup.GENERAL)
    college("forum","学术动态","xsdt/")
    college("activity","学生活动","xsgz/xshd/")
    college("affairs","学工动态","xsgz/xgdt/")
    college("college","学院动态","xydt/")
    college("research","科研资讯","kxyj/kyzx/")
    college("office","行政工作","tzgg/xzgz/")
    college("graduate","研究生招生","yjspy/zsdt/")
    college("postgrad","研究生教学","yjspy/jxgl/")
    study("jwc","本科生院 · 通知公告","jwc","tzgg/",PageFormat.TEACHING)
    study("jwcnews","本科生院 · 新闻动态","jwc","xwdt/",PageFormat.TEACHING)
    study("calendar","党政办公室 · 学校校历","dzb","cycx/xxxl/",PageFormat.OFFICE)
    study("stuplaza","学工部 · 通知公告","stuplaza","tzgg/",PageFormat.STUDENT)
    study("aid","学工部 · 资助资讯","stuplaza","zzyr/qgzx/",PageFormat.STUDENT)
    study("studentnews","学工部 · 学工要闻","stuplaza","xgyw/",PageFormat.STUDENT)
    study("mental","学工部 · 心理健康活动","stuplaza","xljk/hdzx/",PageFormat.STUDENT)
    study("guides","学工部 · 办事指南","stuplaza","xssw/bszn/",PageFormat.STUDENT)
    study("youth","校团委 · 通知公告","youth","tzgg/",PageFormat.YOUTH)
    study("youthnews","校团委 · 新闻速递","youth","xwsd/",PageFormat.YOUTH)
    advanced("gradadmit","研究生院 · 招生通知","gd","zsxx/tzgg/",PageFormat.GRADUATE)
    advanced("gradstudy","研究生院 · 培养管理","gd","pygl/tzgg/",PageFormat.GRADUATE)
    advanced("gradservice","研究生院 · 学生管理","gd","yjsgl/tzgg/",PageFormat.GRADUATE)
    advanced("gradabroad","研究生院 · 国际交流","gd","gjjl/lxtz/",PageFormat.GRADUATE)
    advanced("exchange","国际交流与合作处 · 通知","gjc","xwdt_new/tzgg_1/",PageFormat.EXCHANGE)
    advanced("regional","港澳台办公室 · 通知","gjc","gatsw_new/tzgg/",PageFormat.EXCHANGE)
    advanced("abroad","国际教育学院 · 出国留学","sie","cglx/tzgg/",PageFormat.ARTICLE_LIST)
    life("health","校医院 · 通知公告","hp","tzgg/",PageFormat.ARTICLE_LIST)
    life("insurance","校医院 · 大学生医保","hp","ylfw/dxsyb/",PageFormat.ARTICLE_LIST)
    life("reimburse","校医院 · 医疗费报销","hp","ylfw/ylfbx/",PageFormat.ARTICLE_LIST)
    life("finance","财务处 · 通知公告","jcc","tzgg/",PageFormat.FINANCE)
    life("safety","保卫处 · 通知公告","bwc","tzgg/",PageFormat.SECURITY)
    life("hq","后勤集团 · 通知公告","hq","tzgg/",PageFormat.LOGISTICS)
    life("hqnews","后勤集团 · 新闻动态","hq","xwzx/xwdt/",PageFormat.LOGISTICS)
    life("housing","后勤管理处 · 公告","hqglc","tzgg/",PageFormat.HOUSING)
    life("network","网络信息中心 · 通知","nic","notices/",PageFormat.NETWORK)
    addList("portal","综合信息网 · 校内动态","i","",PageFormat.PORTAL,CampusGroup.INTRANET)
}

private val articlePath=Regex("""(20\d{4})/t(20\d{6})_\d{1,16}\.s?html?""")
private val portalArticle=Regex("""/(?:[A-Za-z0-9_-]{1,50}/){1,6}20\d{4}/t20\d{6}_\d{1,16}\.s?html?""")
private val portalList=Regex("""/(?:xxtg|lgjz|zhxw)/(?:index\.s?html?)?""")
private val longDate=Regex("""(?<!\d)(20\d\d)[年./-](\d{1,2})[月./-](\d{1,2})日?(?!\d)""")
private val monthDate=Regex("""(?<![\d./-])(\d{1,2})[月./-](\d{1,2})日?(?![\d./-])""")
private val nextIndex=Regex("""createPageHTML\s*\(\s*(\d{1,5})\s*,\s*(\d{1,5})\s*,\s*["']index["']\s*,\s*["']shtml["']""")
private fun CampusPage.resolveSameHost(raw:String):URI? {
    if(raw.isBlank() || raw.length>600 || raw.contains('\\') || raw.contains('%') || raw.contains(".."))return null
    val base=URI(url)
    val dest=runCatching{base.resolve(raw.trim())}.getOrNull()?:return null
    if(dest.scheme!=base.scheme || dest.rawAuthority!=base.host || dest.host!=base.host ||
        dest.userInfo!=null || dest.port!=-1 || dest.rawQuery!=null || dest.fragment!=null)return null
    return dest
}
fun CampusPage.article(raw:String):String? {
    val dest=resolveSameHost(raw)?:return null
    val path=dest.rawPath
    if(localOnly) {
        if(!portalArticle.matches(path))return null
    } else {
        val root=URI(url).path
        if(!path.startsWith(root) || !articlePath.matches(path.removePrefix(root)))return null
    }
    return dest.toASCIIString()
}
val intranetPage:CampusPage get()=campusPages.single{it.localOnly}
fun campusPortalArticle(raw:String):Boolean =
    raw.startsWith("http://i.whut.edu.cn/") && intranetPage.article(raw)==raw

// A public index often links to an intranet-only article. Keep its visible metadata without
// giving the public reader permission to make a request to a different host.
internal fun CampusPage.publishedLink(target:String):String? =
    article(target) ?: target.takeIf{!localOnly && campusPortalArticle(it) &&
        it.substringAfter("http://i.whut.edu.cn/").substringBefore('/') in setOf("xxtg","lgjz","zhxw")}

fun campusHttpArticle(raw:String)=raw.startsWith("http://") && campusPages.any{it.plain && it.article(raw)==raw}
fun CampusPage.mayRead(target:String):Boolean {
    if(target==url || article(target)==target)return true
    if(!localOnly)return target==url+"index_1.shtml" || target==url+"index_2.shtml"
    return resolveSameHost(target)?.let{it.toASCIIString()==target && portalList.matches(it.rawPath)}==true
}
private fun Element.value(selector:String)=selectFirst(selector)?.text()?.trim().orEmpty()
private fun String.fullDay():Long? {
    val (year,month,day)=longDate.find(this)?.destructured?:return null
    return parseDay(year+"-"+month.padStart(2,'0')+"-"+day.padStart(2,'0'))
}
// Some school lists print only MM-DD. Accept this only near a dated CMS item, never use the device year.
private fun String.listDay(link:String):Long? {
    fullDay()?.let{return it}
    if(longDate.containsMatchIn(this))return null
    val (m,d)=monthDate.find(this)?.destructured?:return null
    val code=articlePath.find(link)?.groupValues?.get(2)?:return null
    val anchor=runCatching{LocalDate.parse(code,java.time.format.DateTimeFormatter.BASIC_ISO_DATE)}.getOrNull()?:return null
    return (-1..1).mapNotNull {offset->parseDay("${anchor.year+offset}-${m.padStart(2,'0')}-${d.padStart(2,'0')}")}
        .singleOrNull{abs(it-anchor.toEpochDay())<=45}
}
private fun checkedDocument(html:String,url:String):org.jsoup.nodes.Document {
    require(html.length in 1..1_800_000){"网页为空或过大"}
    val doc=Jsoup.parse(html,url)
    require(doc.selectFirst("input[type=password],form[action*=login],meta[http-equiv=refresh]")==null &&
        !doc.title().anyOf("统一身份认证","登录","请认证","自动跳转","访问受限","验证码")){
        "网站要求登录或网络认证，未读取受限内容"
    }
    doc.select("script,style,noscript,iframe,input,button,select,textarea,template,nav,footer,[hidden],[aria-hidden=true]").remove()
    return doc
}

data class CampusListing(val items:List<Incoming>,val more:List<String>)

fun CampusPage.listing(html:String,at:Long=now(),address:String=url):CampusListing {
    require(mayRead(address))
    val doc=checkedDocument(html,address)
    val from=URI(address)
    val more=if(localOnly && address==url) {
        doc.select("a[href]").asSequence().mapNotNull{resolveSameHost(it.attr("href"))}
            .filter{portalList.matches(it.rawPath)}.map{it.toASCIIString()}.distinctBy{it.substringBefore("index.")}.take(3).toList()
    }else if(!localOnly) {
        val (pages,index)=nextIndex.find(html)?.let{it.groupValues[1] to it.groupValues[2]}?:Pair("1","0")
        val next=index.toInt()+1
        listOf(url+"index_$next.shtml").filter{next<pages.toInt() && next<=2 &&
            address==(if(next==1)url else url+"index_1.shtml")}
    }else emptyList()
    val result=doc.select(format.rows).asSequence().take(if(localOnly)600 else 100).mapNotNull { row->
        val a=when(format){
            PageFormat.PORTAL,PageFormat.GRADUATE->row
            PageFormat.STUDENT->row.selectFirst("dt a[href]")
            else->row.selectFirst("a[href]")
        }?:return@mapNotNull null
        val raw=a.attr("href")
        if(raw.contains("..") || raw.contains('\\') || raw.contains('%'))return@mapNotNull null
        val link=publishedLink(runCatching {from.resolve(raw).toASCIIString()}.getOrNull()?:return@mapNotNull null)?:return@mapNotNull null
        val stamp=when(format) {
            PageFormat.SCHOOL,PageFormat.OFFICE,PageFormat.LOGISTICS,PageFormat.HOUSING,PageFormat.SECURITY->row.value("span")
            PageFormat.ARTICLE_LIST->row.value("i")
            PageFormat.FINANCE->row.value("strong")
            PageFormat.EXCHANGE->row.value(".d")
            PageFormat.GRADUATE->a.value("time.article-table-date")
            PageFormat.NEWS->row.value(".keyword")
            PageFormat.COLLEGE->{
                val parts=row.select(".date1 p")
                if(parts.size==2)parts[1].text()+"-"+parts[0].text() else row.value(".date")
            }
            PageFormat.STUDENT->row.select(".time p").reversed().joinToString("-"){it.text()}
            PageFormat.NETWORK->row.value(".ym")+"-"+row.value(".day")
            PageFormat.TEACHING,PageFormat.YOUTH->row.value(".date")
            PageFormat.PORTAL->{
                val parent=a.closest("li,tr,dd")?:a.parent()?:return@mapNotNull null
                if(parent.select("a[href]").mapNotNull{article(it.attr("href"))}.distinct().size>1)return@mapNotNull null
                parent.value(".date,.time,time,span[class*=date],span[class*=time]").ifBlank {
                    parent.clone().apply{select("a").remove()}.text().takeIf{it.length<=90}.orEmpty()
                }
            }
        }
        val day=stamp.listDay(link)?:return@mapNotNull null
        if(day>today(at) || day<=0)return@mapNotNull null
        val name=cleanText(a.attr("title").trim().ifBlank{when(format){
            PageFormat.NEWS,PageFormat.COLLEGE->a.value(".title")
            PageFormat.TEACHING->a.value(".news-title")
            PageFormat.NETWORK->a.value(".post-title")
            PageFormat.GRADUATE->a.value(".article-table-title-text")
            PageFormat.LOGISTICS->a.value("h5")
            PageFormat.PORTAL->a.clone().apply{select("span.date,.time,time").remove()}.text()
            else->a.text()
        }})
        if(name.length !in 3..400 || name=="查看更多")return@mapNotNull null
        Incoming(name,title,time(day,0),link,dateOnly=true)
    }.distinctBy{it.link}.sortedByDescending{it.at}.take(80).toList()
    require(result.isNotEmpty() || localOnly && more.isNotEmpty()) {
        if(localOnly)"未找到可核实的校内列表，请检查校园网与访问权限" else "栏目格式变化或没有可核对的公开条目"
    }
    return CampusListing(result,more)
}
fun CampusPage.parse(html:String,at:Long=now()):List<Incoming> = listing(html,at).items

fun CampusPage.extractArticle(link:String,html:String):String {
    require(article(link)==link)
    val doc=checkedDocument(html,link)
    val section=doc.selectFirst(".TRS_UEDITOR,.TRS_Editor,.TRS_EDITOR,.wp_articlecontent")?:return ""
    section.select("style,script,button,select,textarea,input,object,embed,.attachment,[style*=display:none],[style*=display: none]").remove()
    val pieces=section.select("p,li,tr").filter{it.parents().none {p->p!=section&&p.tagName() in setOf("p","li","tr")}}
    val content=if(pieces.isEmpty())section.text() else pieces.joinToString("\n"){it.text().trim()}
    val text=cleanText(content).trim()
    if(text.length<8 || text.anyOf("请先登录","请登录后","验证码登录","您没有访问权限","登录后查看"))return ""
    return if(text.length<=3200)text else text.take(3200).trimEnd{it.isHighSurrogate()}+"…"
}
