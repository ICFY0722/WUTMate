package cn.wutmate.domain

import org.junit.Test
import org.junit.Assert.*

class CampusTest {
    private val page=campusPages.first()
    private val at=time(parseDay("2026-12-22")!!,900)
    private val link="./202612/t20261221_12345.shtml"
    private val example="""<div class="doclist_content_list"><ul>
        <li><a href="$link" title="课表调整公示">简写</a><span>2026年12月18日</span></li>
        <li><a href="https://fake.example.com/">错误链接</a><span>2026年12月18日</span></li>
        <li><a href="$link">无日期通知</a></li></ul></div>"""
    @Test fun publicItemsNeedDateAndSameOrigin() {
        val r=page.parse(example,at).single()
        assertEquals(page.url+link.removePrefix("./"),r.link)
        assertEquals("课表调整公示",r.content)
        assertEquals("2026-12-18",date(today(r.at)).toString())
        assertTrue(r.dateOnly)
        for(raw in listOf("http://example.org", "javascript:alert(1)",link+"?id=secret","../$link","https://www.whut.edu.cn@example.org/","#$link"))
            assertNull(page.article(raw))
        assertThrows(IllegalArgumentException::class.java){page.parse("<html>请登录</html>")}
        assertThrows(IllegalArgumentException::class.java){page.parse(example.replace("12月18","13月18"),at)}
    }
    @Test fun collegeAndNewsDifferentFormats() {
        val college=campusPages.first{it.format==PageFormat.COLLEGE}
        val p="""<ul class="list1"><li><a href="$link"><div class="date1"><p>12-02</p><p>2026</p></div>
            <div class="text"><p class="title">学期活动通知</p><p>不应读取</p></div></a></li></ul>"""
        assertEquals("学期活动通知",college.parse(p,at).single().content)
        val news=campusPages.first{it.format==PageFormat.NEWS}
        val n="""<ul class="newslist"><li><a href="$link" title="公开报告会"><span class="keyword">2026-12-02</span></a></li></ul>"""
        assertEquals(parseDay("2026-12-02"),today(news.parse(n,at).single().at))
    }
    @Test fun historicalItemsAndExcerptsNeverTriggerTasks() {
        val f=page.feed().copy(enabled=true)
        val rows=listOf(Incoming("紧急通知：软件9901班明天晚上八点前必须提交高数作业","学院",at,"https://example.org/1"),
            Incoming("教学工作通知","学院",at-8*DAY,"https://example.org/2"))
        val data=Data().applySync(f,rows,at)
        assertEquals(2,data.messages.size)
        assertTrue(data.todos.isEmpty())
        assertTrue(data.messages.first().info.review)
        assertTrue(data.messages.last().archived)
        assertTrue(data.messages.last().read)
        val next=data.applySync(data.feeds.single(),rows,at+1)
        assertEquals(2,next.stat(today(at)).received)
        assertEquals(2,next.messages.size)
    }
    @Test fun firstSyncIsBounded() {
        val rows=(1..22).map {Incoming("公开公示$it","学院",at-it,tag=it.toString())}
        val data=Data().applySync(page.feed(),rows,at)
        assertEquals(3,data.messages.size)
        assertEquals(22,data.feeds.single().seen.size)
        assertEquals(3,data.applySync(data.feeds.single(),rows,at+DAY).messages.size)
    }
}
