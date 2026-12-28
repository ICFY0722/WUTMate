package cn.wutmate.domain

import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class CampusRecoveryTest {
    private val at=time(parseDay("2026-12-27")!!,660)
    private val health=campusPages.single{it.id=="health"}
    private val portal=intranetPage
    private val remote="http://i.whut.edu.cn/xxtg/qtdw/xyy/202612/t20261225_1444644.shtml"
    private val html="""<div class="art_list"><ul><li>
        <span><a href="$remote">校医院值班安排</a></span><i>2026-12-25</i>
        </li></ul></div>"""
    private val home="""<ul><li><a href="$remote">校医院值班安排</a><time>2026-12-25</time></li></ul>"""
    private val article="""<section class="TRS_UEDITOR"><p>请软件9901班在12月30日晚八点前提交作业。</p></section>"""
    private suspend fun start():Data {
        val d=Data().subscribe(listOf(health),true)
        val f=health.at(d)
        val batch=CampusReader(health){url->assertEquals(health.url,url);html}.read(f,at)
        assertTrue(batch.partial.contains("综合信息网"))
        assertEquals(remote,batch.items.single().link)
        return d.applySync(f,batch,at)
    }

    @Test fun publicIndexCannotAuthorizeACampusRequest()=runBlocking {
        val d=start()
        assertFalse(health.mayRead(remote))
        assertTrue(portal.mayRead(remote))
        assertTrue(d.pendingQuotes(portal,at).isEmpty())
        assertTrue(d.pendingQuotes(health,at).isEmpty())
        assertEquals("校医院值班安排",d.messages.single().text)
        val granted=d.subscribe(listOf(portal),true)
        assertEquals(listOf(remote),granted.pendingQuotes(portal,at))
        val paused=granted.subscribe(listOf(health),false)
        assertTrue(paused.pendingQuotes(portal,at).isEmpty())
        assertTrue(granted.pendingQuotes(portal,at+8*DAY).isEmpty())
        val cleared=granted.prune(at,clear=true)
        assertTrue(cleared.pendingQuotes(portal,at).isEmpty())
        assertTrue(granted.copy(feeds=granted.feeds.map{it.copy(seen=emptyList())}).pendingQuotes(portal,at).isEmpty())
        granted.snapshot(at).validate()
    }

    @Test fun restrictedUrlsAndExternalTargetsAreNeverRead(){
        for(link in listOf(remote+"?a=1",remote+"#test",remote.replace("i.whut","i-test.whut"),
            remote.replace("/xxtg/","/login/"),remote.replace("/qtdw/","/../"),remote.replace("cn/","cn:80/"),
            remote.replace("i.whut","user@i.whut"),remote.replace("i.whut","host.invalid/#i.whut"))){
            assertThrows(IllegalArgumentException::class.java){health.parse(html.replace(remote,link),at)}
        }
    }

    @Test fun campusReaderFillsTheExistingPublicTitleOnlyAfterOptIn()=runBlocking {
        val d=start().subscribe(listOf(portal),true)
        val calls=mutableListOf<String>()
        val p=portal.at(d)
        val batch=CampusReader(portal){target->
            calls+=target
            when(target){portal.url->home;remote->article;else->error("Unexpected URI")}
        }.read(p,at,d.pendingQuotes(portal,at)+listOf("http://other.example",health.url,remote+"?x=1"))
        assertEquals(listOf(portal.url,remote),calls)
        val result=d.applySync(p,batch,at)
        val saved=result.messages.single()
        assertEquals(d.messages.single().id,saved.id)
        assertTrue(saved.origins.all{it.quotedWeb()})
        assertTrue(saved.text.contains("作业"))
        assertEquals(2,saved.origins.size)
        assertTrue(saved.reviewPending)
        assertFalse(saved.analysisPending)
        assertTrue(result.pendingQuotes(portal,at).isEmpty())
        assertTrue(result.todos.isEmpty() && result.courses.isEmpty())
        result.snapshot(at).validate()
        val before=d.messages.single().review(true,at)
        val marked=d.copy(messages=listOf(before)).applySync(p,batch,at)
        assertFalse(marked.messages.single().reviewPending)
        assertEquals(before.text,marked.messages.single().text)
        assertEquals(before.info,marked.messages.single().info)
        assertTrue(marked.messages.single().origins.first().quotedWeb())
    }

    @Test fun delayedDetailsRotateAndCannotCreateTasksOrDuplicateTitles()=runBlocking {
        val d=Data().subscribe(listOf(health),true)
        val list="""<div class="art_list"><ul>"""+(1..13).joinToString(""){i->
            """<li><span><a href="./202612/t20261225_$i.shtml">第${i}次轮值</a></span><i>2026-12-25</i></li>"""
        }+"</ul></div>"
        var calls=0
        val reader=CampusReader(health){link->
            if(link==health.url)list else {
                calls++
                if(calls==1)throw IOException()
                article
            }
        }
        suspend fun sync(s:Data):Data {
            val source=health.at(s)
            val batch=reader.read(source,at,s.pendingQuotes(health,at))
            return s.applySync(source,batch,at)
        }
        val first=sync(d)
        assertEquals(6,calls)
        assertTrue(health.at(first).incomplete)
        assertEquals(8,first.pendingQuotes(health,at).size)
        val second=sync(first)
        assertEquals(12,calls)
        assertEquals(2,second.pendingQuotes(health,at).size)
        val last=sync(second)
        assertEquals(14,calls)
        assertFalse(health.at(last).incomplete)
        assertTrue(last.pendingQuotes(health,at).isEmpty())
        assertEquals(13,last.messages.size)
        assertTrue(last.messages.all{it.origins.single().quotedWeb() && it.reviewPending})
        assertTrue(last.todos.isEmpty())
    }

    @Test fun aPinnedOldArticleMustNotHideAnUnseenSecondPage()=runBlocking {
        val initial=health.parse(html,at).single()
        val page1=html.replace("</ul>","""<li><a href="./202612/t20261225_88.shtml">新增安排</a><i>2026-12-26</i></li></ul>""")+
            """<script>createPageHTML(3,0,"index","shtml","p")</script>"""
        val page2=html.replace(remote,"./202612/t20261225_89.shtml").replace("校医院值班安排","第二页公告")
        val f=health.feed().copy(enabled=true,detailed=true,lastOk=at-DAY,seen=listOf(initial.marker()))
        val batch=CampusReader(health){when(it){health.url->page1;health.url+"index_1.shtml"->page2;else->article}}.read(f,at)
        assertEquals(3,batch.items.size)
        assertTrue(batch.items.any{it.content=="第二页公告"})
    }
}
