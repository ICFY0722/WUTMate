package cn.wutmate.domain

import org.junit.Assert.*
import org.junit.Test

class FollowUpTest {
    private val mon=parseDay("2026-09-07")!!
    private val at=time(mon,630)
    private val math=Course(name="高等数学",onDay=mon)
    private val first="请于明天晚上八点前交高数第一次作业"
    private val start=Data(courses=listOf(math)).ingest(first,"高数群",at,received=at)
    private fun Data.more(text:String,source:String="高数群",delta:Long=1)=ingest(text,source,at+delta,received=at+delta)
    @Test fun aliasesAndDifferentNumberFormatsPreserveDeadline() {
        val next=start.more("提醒大家在明天20:00前提交高等数学第1次作业","学习通")
        val corrected=next.more("更正，高等数学作业1延期至周四晚上9点提交。","班群",2)
        assertEquals(math.id,corrected.todos.single().courseId)
        assertEquals(3,corrected.todos.single().sources.size)
        assertEquals(start.messages.single().id,next.messages.first().linkedId)
        assertEquals(next.messages.first().id,corrected.messages.first().linkedId)
        assertEquals(time(mon+3,1260),corrected.messages.first().info.deadline)
        assertEquals(time(mon+1,1200),corrected.todos.single().due)
        assertTrue(corrected.messages.first().reviewPending)
    }
    @Test fun independentCoursesGradesAndChapterDoNotLink() {
        val d=start.more("明天20:00前提交大学英语第1次作业","英语群")
        assertEquals(2,d.todos.size)
        assertEquals("",d.messages.first().linkedId)
        val c=d.more("请于明天20:00前提交高等数学第一章作业")
        assertEquals(3,c.todos.size)
        val mismatch=c.more("2024级高数第1次作业延期至周五18:00提交")
        assertEquals("",mismatch.messages.first().linkedId)
        assertTrue(mismatch.todos.all { it.sources.size==1 })
        val change=d.more("高数上课改到周三上午10点，教室待定")
        assertEquals("",change.messages.first().linkedId)
        assertTrue(change.todos.all { it.sources.size==1 })
    }
    @Test fun unspecifiedAudienceDoesNotAssumeMembership(){
        assertTrue(start.profile.grade.isEmpty() && start.profile.group.isEmpty())
        for(audience in listOf("软件9901班","2024级")){
            val result=start.more(audience+"高数第1次作业延期至周五18:00提交")
            assertEquals("",result.messages.first().linkedId)
            assertTrue(result.messages.first().reviewPending)
            assertEquals(start.todos.single().sources,result.todos.single().sources)
        }
        val known=start.copy(profile=Profile(grade="2024级"))
        val corrected=known.more("2024级高数第1次作业延期至周五18:00提交")
        assertEquals(start.messages.single().id,corrected.messages.first().linkedId)
    }
    @Test fun uncertainSourceAndConcurrentClassesRequireReview() {
        val d=start.more("明天20:00前提交大学英语第1次作业","英语群")
        val uncertain=d.more("请于明天晚上八点前提交第一次作业。","主动分享")
        assertEquals(2,uncertain.todos.size)
        assertTrue(uncertain.messages.first().reviewPending)
        assertEquals("",uncertain.messages.first().linkedId)
        val precise=d.more("第一次作业延期至周五18:00提交","英语群")
        assertEquals(d.messages.first().id,precise.messages.first().linkedId)
        val ambiguous=start.more("明天21:00前提交大学英语第一次作业").more("第一次作业取消，不用交")
        assertEquals("",ambiguous.messages.first().linkedId)
        assertEquals(2,ambiguous.todos.size)
        assertTrue(ambiguous.todos.all { !it.done && it.sources.size==1 })
    }
    @Test fun announcementTimeIsNotADueTime() {
        for(t in listOf("明天上午8点开始发布作业，请完成后提交","明早八点发布高数作业，请按要求完成",
            "明天10:00起可上传第1次作业", "作业发布时间为明天10:00，请及时提交","明天20:00开放提交作业")) {
            val d=Data().more(t)
            assertTrue(t,d.todos.isEmpty())
            assertTrue(t,d.messages.single().reviewPending)
            assertEquals(t,0L,d.messages.single().info.deadline)
        }
    }
    @Test fun splitClocksAreReadWithoutJoiningSeparateClauses() {
        assertEquals(time(mon+2,600),parseMoment("后天上午十\n点",at).at)
        assertEquals(time(mon+1,1230),parseMoment("明天20：\n30截止",at).at)
        assertEquals(time(mon+1,480),parseMoment("明天上午\n八点",at).at)
        assertEquals(0L,parseMoment("明天开会。\n下午三点讨论材料。",at).at)
        assertEquals(time(mon+3,1080),parseMoment("今天发布，截止周四18:00，周五公布名单。",at).at)
        assertEquals(0L,parseMoment("截止周四18:00或周五18:00",at).at)
        val body="高数明天调课，改至后天上午十\n点，教室为教一楼 205。"
        val n=Data().more(body).messages.single()
        assertEquals(600,n.proposal().start)
        assertEquals(body,n.text)
    }
    @Test fun rejectJsonCoercion() {
        val source="第一次作业第1题"
        for(invalid in listOf(
            """{"topic":"作业任务","summary":"第一次作业","confidence":"85"}""",
            """{"topic":"作业任务","summary":"第一次作业","confidence":85.5}""",
            """{"topic":"作业任务","summary":1,"confidence":85}""",
            """{"topic":"作业任务","summary":"第一次作业","confidence":85,"headline":1}"""
        ))assertNull(validateModel(invalid,source,Data().analyze(source,at),"测试"))
    }
    @Test fun reviewingDoesNotInventDatesOrTriggerJobs() {
        val n=Data().more("下周前完成作业").messages.single().copy(analysisPending=true)
        assertTrue(n.reviewPending)
        val reviewed=n.review(true,at)
        assertFalse(reviewed.reviewPending)
        assertFalse(reviewed.analysisPending)
        assertEquals(n.info,reviewed.info)
        assertEquals(0L,reviewed.info.deadline)
        assertTrue(reviewed.review(false).reviewPending)
        assertFalse(n.copy(scheduleHandled=true).reviewPending)
        assertEquals(at,codec.decodeFromString<Notice>(codec.encodeToString(reviewed)).reviewedAt)
    }
    @Test fun oldReferencesRemovedWithoutBreakingUndo() {
        val original=start.messages.single().id
        val linked=math.copy(sourceId=original)
        val a=start.revise("来源",listOf(math),listOf(linked),original)
        val b=a.revise("改教室",listOf(linked),listOf(linked.copy(place="教三楼 203")),original)
        val c=b.removeNotices(setOf(original))
        assertTrue(c.revisions.all { it.sourceId.isEmpty() && (it.before+it.after).all { course->course.sourceId.isEmpty() } })
        val undo=c.undo(c.revisions.first())
        assertEquals(math,undo.courses.single())
        assertEquals(math,undo.undo(undo.revisions[1]).courses.single())
    }
    @Test fun backupCannotOverwriteLaterDecisions() {
        val snapshot=start.snapshot(at)
        val old=Data()
        val changes=listOf(old.copy(labels=listOf(Label("a",true,true,"规则"))),
            old.copy(revisions=listOf(Revision(label="调整",before=emptyList(),after=emptyList()))),
            old.copy(capture=Capture(listener=true)),old.copy(feeds=listOf(Feed("id","来源",enabled=true))))
        for(current in changes)assertThrows(IllegalArgumentException::class.java){snapshot.restoreOn(current,old)}
        assertEquals(1,snapshot.restoreOn(old.count(mon){copy(tasks=1)},old).stat(mon).tasks)
    }
    @Test fun dailySummaryClearlyScopesTomorrow() {
        val d=Data().todo(Todo(title="查资料",due=time(mon+1,1200)))
        assertTrue(d.brief(mon,at).contains("明天有 1 项待办到期"))
        assertTrue(d.brief(mon+1,at).contains("有 1 项待办"))
        assertTrue(d.brief(mon+2,at).startsWith("后天"))
    }
}
