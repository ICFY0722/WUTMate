package cn.wutmate.domain

import org.junit.Test
import org.junit.Assert.*

class AssistantTest {
    private val d=parseDay("2026-12-22")!!
    private val now=time(d,600)
    private val early=Course(name="计算机导论",onDay=d+1,start=480,end=574,place="南楼")
    private val exam=Course(name="高等数学",onDay=d+4,start=840,end=949,exam=true)
    private val item=Todo(title="汇报",due=time(d,1080),created=now)
    private val state=Data(profile=Profile(group="软件9901班"),courses=listOf(early,exam),todos=listOf(item))
    @Test fun noUnsupportedConclusion() {
        assertTrue("不能判断" in Data().answer("我明天早八吗？",now).text)
        assertTrue("不能确认" in Data().answer("明天下午有空吗？",now).text)
        assertTrue("没有" in state.answer("我明天有没有期末考试？",now).text)
        assertTrue("没有" in state.answer("最近有没有英语考试？",now).text)
        assertTrue(state.answer("删除所有的任务",now).draft==null)
    }
    @Test fun groundedAnswers() {
        val a=state.answer("我明天早八吗？",now)
        assertEquals(listOf("c:"+early.id),a.refs)
        assertTrue("南楼" in a.text && "08:00" in a.text)
        assertTrue("高等数学" in state.answer("最近有没有高数考试？",now).text)
        assertTrue("汇报" in state.answer("今天还有什么任务没完成？",now).text)
        assertTrue("14:00" in state.answer("明天下午有空吗？",now).text)
        assertTrue("10:05" in state.answer("今天什么时候适合去健身？",now).text)
        assertTrue("同学" in state.answer("我的档案",now).text)
    }
    @Test fun noticesKeepReferences() {
        val n=state.ingest("软件9901班紧急通知，计算机导论明天停课","班群",now,received=now)
        for(q in listOf("本周有没有老师通知调课？","哪些消息与我有关？","我最近错过了什么重要通知？"))
            assertEquals(q,listOf("n:"+n.messages.single().id),n.answer(q,now).refs)
        assertTrue(n.notice(n.messages.single().copy(read=true)).answer("错过了什么重要消息",now).refs.isEmpty())
    }
    @Test fun exactDraftOnlyAndNeverWrites() {
        val a=state.answer("提醒我明天晚上八点交作业。",now)
        val t=requireNotNull(a.draft)
        assertEquals(time(d+1,1200),t.due)
        assertEquals("交作业",t.title)
        assertEquals(listOf(0),t.rule!!.early)
        assertNull(state.answer("提醒我明天八点交作业",now).draft)
        assertNull(state.answer("提醒我大概明天晚上八点左右交作业",now).draft)
        assertEquals(1,state.todos.size)
        assertNull(state.todo(t).answer("提醒我明天晚上八点交作业。",now).draft)
    }
    @Test fun commandRequiresUnambiguousSource() {
        val q="把这项任务改成提前两小时响铃。"
        val other=Todo(title="写论文",due=time(d+1,1000))
        val both=state.todo(other)
        assertNull(both.answer(q,now).replacement)
        val t=both.log(Turn(user=false,text="待办",links=listOf("t:"+other.id))).answer(q,now)
        assertEquals(other,t.previous)
        assertEquals(listOf(120),t.replacement!!.rule!!.early)
        assertEquals(Sound.RING,t.replacement.rule!!.sound)
        assertNull(other.rule)
        assertNull(state.answer(q,time(d,1070)).replacement)
    }
    @Test fun planAvoidsBusyTime() {
        val test=state.copy(courses=listOf(exam.copy(onDay=monday(d)+10),early.copy(onDay=monday(d)+7,start=480,end=1080)))
        val plan=test.answer("帮我安排下一周的复习计划。",now)
        assertTrue(plan.text.contains("18:10"))
        assertTrue("高等数学" in plan.text)
        assertTrue("d:${monday(d)+7}" in plan.refs)
        assertFalse("汇报" in plan.text)
    }
    @Test fun rejectsAnyUnbackedModelContent() {
        val input=listOf(Evidence("n:A","甲"),Evidence("t:B","乙"))
        assertEquals(input.reversed(),checkedOrder("[2,1]",input))
        for(text in listOf("[]","[3]","[0]","[2,2]","[true]","[\"1\"]","{\"do\":\"clear\"}","[1] 新的日期"))
            assertNull(text,checkedOrder(text,input))
    }
}
