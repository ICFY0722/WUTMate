package cn.wutmate.domain

import java.io.IOException
import kotlinx.coroutines.*
import kotlinx.serialization.decodeFromString
import org.junit.Assert.*
import org.junit.Test

class CampusAutomationTest {
    private val time=time(parseDay("2026-12-27")!!,1120)
    private val ref="./202612/t20261225_1000.shtml"
    private fun page(id:String)=campusPages.single{it.id==id}
    private fun news(day:Int,more:Boolean=false):String = """<ul class="newslist"><li>
        <a href="./202612/t20261225_$day.shtml" title="公开活动第${day}场"><span class="keyword">2026-12-$day</span></a>
        </li></ul>""" + if(more)"""<script>createPageHTML(4,0,"index","shtml","p")</script>""" else ""
    @Test fun pathsAndMetadataArePinned(){
        assertEquals(campusPages.size,campusPages.map{it.id}.distinct().size)
        assertEquals(campusPages.size,campusPages.map{it.url}.distinct().size)
        assertEquals(1,campusPages.count{it.localOnly})
        assertTrue(campusPages.size>=33)
        for(p in campusPages){
            assertTrue(p.host.endsWith(".whut.edu.cn"))
            assertEquals(p.url.startsWith("http:"),p.plain)
            assertTrue(p.mayRead(p.url))
            for(bad in listOf("/logout","https://other.invalid","http://127.0.0.1/x","//user@${p.host}/",
                p.url+"index_3.shtml",p.url+"index_1.shtml?token=1",p.url+"index_1.shtml#id",p.url+"../"+ref,
                p.url+"%2f"+ref,p.url+"index_1.shtml/extra",p.url.replace(".cn/",".cn:8042/")+ref))assertFalse(p.mayRead(bad))
        }
        assertFalse(campusHttpArticle("http://jwc.whut.edu.cn/x/202612/t20261225_123.shtml"))
        assertFalse(campusHttpArticle("http://jwc.whut.edu.cn/tzgg/202612/t20261225_123.shtml?open"))
        val old=codec.decodeFromString<Feed>("""{"id":"web:school","type":"web","title":"学校动态","enabled":true}""")
        assertFalse(old.detailed)
        assertFalse(old.incomplete)
    }
    @Test fun collegeStudentLogisticsAndYouthUseDisplayedDate(){
        val linked="""<a title="资料领取时间" href="$ref">资料领取</a>"""
        val cases=mapOf(
            "student" to """<ul class="picture2"><li><a href="$ref"><h3 class="title">资料领取时间</h3><p class="date">2026-12-23</p></a></li></ul>""",
            "stuplaza" to """<div class="txtlist"><div class="box"><div class="time"><p>23</p><p>2026-12</p></div><dl><dt>$linked</dt><dd>不读此项</dd></dl></div></div>""",
            "network" to """<ul class="post-list"><li><a href="$ref"><span class="day">23</span><span class="ym">2026-12</span><b class="post-title">资料领取时间</b></a></li></ul>""",
            "youth" to """<div class="cyxz"><ul><li>$linked<span class="date">2026-12-23</span></li></ul></div>""",
            "hq" to """<div class="newsList88"><ul><li>$linked<span>2026-12-23</span></li></ul></div>""",
            "calendar" to """<ul class="art-list"><li>$linked<span>2026-12-23</span></li></ul>""",
            "housing" to """<div class="wzlist01"><ul><li>$linked<span>2026-12-23</span></li></ul></div>"""
        )
        for((id,html) in cases){
            val row=page(id).parse(html,time).single()
            assertEquals("2026-12-23",date(today(row.at)).toString())
            assertEquals("资料领取时间",row.content)
            assertEquals(page(id).plain,campusHttpArticle(row.link))
        }
    }
    @Test fun monthDayDoesNotFollowPhoneYearOrAssumeFileDate(){
        val p=page("jwc")
        fun html(m:String)= """<ul class="news-items"><li><a href="./202601/t20260102_81.shtml">
            <span class="date">$m</span><span class="news-title">考试安排通知</span></a></li></ul>"""
        assertEquals("2025-12-31",date(today(p.parse(html("12-31"),time).single().at)).toString())
        for(invalid in listOf("07-30","02-31","2026-13-02","今天",""))assertThrows(IllegalArgumentException::class.java){p.parse(html(invalid),time)}
    }
    @Test fun campusIndexFollowsOnlyItsRecognizedPublicSections()=runBlocking {
        val p=page("portal")
        val visited=mutableListOf<String>()
        val batch=CampusReader(p){url->
            visited+=url
            when(url){
                p.url->"""<a href="/xxtg/">校园通知</a><a href="/tpass/login">认证</a>
                    <a href="http://other.example/lgjz/">假入口</a><a href="/lgjz/">讲座</a>
                    <a href="http://i.whut.edu.cn:81/xxtg/">外部</a>"""
                p.url+"xxtg/"->"""<ul>
                    <li><a href="./xyb/abc/202612/t20261225_23.shtml">校内选课公告</a><span>12-24</span></li>
                    <li><a href="./xyb/abc/202612/t20261225_99.shtml">无时间条目</a></li>
                    <li><a href="http://other.example/xxtg/202612/t20261225_12.shtml">不应收取</a>2026-12-25</li>
                    </ul>"""
                p.url+"lgjz/"->"""<html><title>统一身份认证</title><input type="password"></html>"""
                p.url+"xxtg/xyb/abc/202612/t20261225_23.shtml"->"""<div class="TRS_UEDITOR"><p>仅供测试的教学通知正文</p></div>"""
                else->error("Unexpected request")
            }
        }.read(p.feed().copy(detailed=true),time)
        assertEquals(4,visited.size)
        assertEquals("校内选课公告",batch.items.single().content)
        assertEquals("仅供测试的教学通知正文",batch.items.single().detail)
        assertTrue(batch.partial.contains("部分校内栏目"))
        assertEquals("2026-12-24",date(today(batch.items.single().at)).toString())
    }
    @Test fun stopAtLoginNoCodeAndNoDatesFromPageText(){
        val p=page("focus")
        for(extra in listOf("<input type='password'>","<title>统一身份认证</title>","<meta http-equiv='refresh' content='2'>",
            "<form action='/login'></form>")) {
            assertThrows(IllegalArgumentException::class.java){p.parse(extra+news(25),time)}
        }
        val fragment="""<form><div class="view TRS_UEDITOR"><p>新的课程信息已经更新。</p>
            <p hidden>秘密</p><script>never</script><p style="display: none">不显示</p><p>请同学们留意。</p></div></form>"""
        val sample=p.extractArticle(p.article(ref)!!,fragment)
        assertTrue(sample.contains("课程信息"))
        assertFalse(sample.anyOf("秘密","never","不显示"))
        assertEquals("",p.extractArticle(p.article(ref)!!,"<div>随意内容不取</div>"))
    }
    @Test fun twoPagesAndExcerptsDeduplicateEvenWhenDetailUnavailable()=runBlocking {
        val p=page("focus")
        val d=Data().subscribe(listOf(p),true)
        val calls=mutableListOf<String>()
        val reader=CampusReader(p){target->
            calls+=target
            when(target){
                p.url->news(25,true)
                p.url+"index_1.shtml"->news(24)
                p.url+"202612/t20261225_25.shtml"->"""<div class="TRS_UEDITOR"><p>请软件9901班明晚八点前提交高数作业。</p></div>"""
                else->throw IOException()
            }
        }
        val f=p.at(d)
        val first=reader.read(f,time)
        assertEquals(4,calls.size)
        assertTrue(first.partial.contains("保留标题"))
        val after=d.applySync(f,first.items,time,first.partial)
        assertEquals(2,after.messages.size)
        assertTrue(after.todos.isEmpty())
        assertTrue(after.messages.all{it.reviewPending && !it.analysisPending})
        assertTrue(after.messages.first().origins.single().quotedWeb())
        val same=reader.read(p.at(after),time+1)
        assertEquals(5,calls.size)
        val last=after.applySync(p.at(after),same.items,time+1)
        assertEquals(after.messages,last.messages)
    }
    @Test fun firstExtendedSyncKeepsAllDatedItemsButLimitsArticleWork()=runBlocking<Unit> {
        val p=page("youth")
        val f=p.feed().copy(enabled=true,detailed=true)
        var count=0
        val result=CampusReader(p){url->
            count++
            if(url==p.url)"""<div class="cyxz"><ul>"""+(1..15).joinToString(""){n->
                """<li><a href="./202612/t20261221_$n.shtml">第${n}个活动</a><span class="date">2026-12-21</span></li>"""
            }+"</ul></div>" else "<div class='TRS_UEDITOR'>本周一至周五均可报名参与</div>"
        }.read(f,time)
        val d=Data().applySync(f,result.items,time)
        assertEquals(15,d.messages.size)
        assertEquals(7,count)
        assertEquals(6,d.messages.count{it.origins.first().quotedWeb()})
        d.snapshot(time).validate()
        val first=d.messages.first()
        val wrong=first.origins.single().copy(link="http://user@evil.invalid/x")
        assertThrows(IllegalArgumentException::class.java){d.notice(first.copy(origins=listOf(wrong))).snapshot(time).validate()}
    }
    @Test fun dueTimesAndSwitchesHandleReconnectionWithoutARequestStorm(){
        val p=page("portal")
        val f=p.feed().copy(enabled=true,lastAttempt=time,lastOk=time)
        assertFalse(f.readyAt(time+59*MINUTE,3))
        assertTrue(f.readyAt(time+180*MINUTE,3))
        val error=f.copy(failure="网络不可用")
        assertFalse(error.readyAt(time+MINUTE,3,true))
        assertTrue(error.readyAt(time+3*MINUTE,3,true))
        assertTrue(error.readyAt(time+30*MINUTE,6))
        assertFalse(error.copy(enabled=false).readyAt(time+DAY,1,true))
        val all=Data().subscribe(campusPages,true)
        assertEquals(campusPages.size,all.webFeeds().size)
        val pause=all.subscribe(listOf(p),false)
        assertFalse(p.at(pause).enabled)
        assertEquals(p.at(all),p.at(all.subscribe(listOf(p),true)))
        assertNotEquals(p.at(all),p.at(pause.subscribe(listOf(p),true)))
        assertTrue(p.at(pause.subscribe(listOf(p),true)).readyAt(time,6))
        assertEquals(campusPages.size,pause.feeds.size)
    }
    @Test fun portalRechecksOnlyNewRoutesAndResetsOnUnsubscribe(){
        val portal=intranetPage
        val d=Data().subscribe(listOf(portal),true)
        val f=portal.at(d).copy(lastAttempt=time,lastCampusRoute=17L)
        assertTrue(f.alreadyCheckedRoute(17L))
        assertFalse(f.alreadyCheckedRoute(18L))
        assertFalse(f.copy(lastCampusRoute=0L).alreadyCheckedRoute(0L))
        assertFalse(f.copy(lastAttempt=0).alreadyCheckedRoute(17L))
        val paused=d.feed(f).subscribe(listOf(portal),false)
        assertEquals(0L,portal.at(paused).lastCampusRoute)
        assertFalse(portal.at(paused.subscribe(listOf(portal),true)).alreadyCheckedRoute(17L))
    }

    @Test fun arrivingBeforeCooldownQueuesTheRemainderInsteadOfMissingTheCampusWindow(){
        val f=page("portal").feed().copy(enabled=true,lastAttempt=time,failure="等待校园网")
        assertEquals(90_000L,f.arrivalDelay(time+30_000,true))
        assertEquals(8_000L,f.arrivalDelay(time+2*MINUTE,true))
        assertEquals(8_000L,f.arrivalDelay(time-1,true))
        assertEquals(60_000L,f.arrivalDelay(time+MINUTE,false))
        val ok=f.copy(lastOk=time,failure="")
        assertFalse(ok.readyAt(time+10*MINUTE,6,true))
        assertEquals(8_000L,ok.arrivalDelay(time+10*MINUTE,true))
        assertNull(ok.arrivalDelay(time+10*MINUTE,false))
        assertEquals(8_000L,ok.copy(incomplete=true).arrivalDelay(time+10*MINUTE,false))
    }
    @Test fun campusArrivalNeverEnablesOtherSourcesOrAPausedSubscription(){
        val d=Data().subscribe(campusPages,true)
        assertEquals(listOf(intranetPage.feed().id),d.webFeeds().filter{it.arrivalDelay(time,true)!=null}.map{it.id})
        assertNull(intranetPage.at(d.subscribe(listOf(intranetPage),false)).arrivalDelay(time,true))
        assertNull(intranetPage.feed().copy(enabled=true,type="mail").arrivalDelay(time,true))
    }
    @Test fun cancellationNeverBecomesASuccessfulPartialResult(){
        val p=page("focus")
        assertThrows(CancellationException::class.java) {
            runBlocking { CampusReader(p){if(it==p.url)news(25,true)else throw CancellationException()}.read(p.feed().copy(detailed=true),time) }
        }
    }
}
