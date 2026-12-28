package cn.wutmate

import android.os.SystemClock
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import cn.wutmate.domain.*
import cn.wutmate.ui.*
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class UserFlowsTest {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    private lateinit var old:Data
    private lateinit var hub:Hub
    @Before fun prepare(){
        isolated()
        old=runBlocking{app.store.load()}
        runBlocking{app.store.update{Data()}}
        ui.runOnUiThread{hub=ViewModelProvider(ui.activity)[Hub::class.java];hub.go(0)}
        waitFor("还没有课程")
    }
    @After fun finish(){
        if(::old.isInitialized)runBlocking{app.store.update{old}}
    }
    private fun waitFor(text:String){
        ui.waitUntil(15_000) {ui.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()}
        ui.waitForIdle()
    }
    private fun tap(text:String){
        waitFor(text)
        ui.onAllNodes(hasText(text) and hasClickAction()).onLast().performClick()
        ui.waitForIdle()
    }
    private fun back(){ui.onNodeWithContentDescription("返回").performClick();ui.waitForIdle()}
    @Test fun weeklyGridAndExamAgenda(){
        val day=monday(today())
        val a=Course(name="线性代数",onDay=day,start=480,end=575,place="西楼",memo="本科教务 · 第 1 至 2 节")
        val b=Course(name="工程力学",onDay=day+9,start=540,end=660,exam=true,place="东楼",memo="本科教务考试 · 座位 08")
        runBlocking{app.store.update{Data(courses=listOf(a,b))}}
        tap("课表")
        waitFor("线性代数")
        ui.onNodeWithText("西楼").assertIsDisplayed()
        tap("线性代数")
        assertEquals(Dest.COURSE_INFO,ui.runOnIdle{hub.page.dest})
        back()
        tap("列表");waitFor("网格");tap("网格")
        tap("考试安排")
        waitFor("工程力学")
        waitFor("本科教务考试 · 座位 08")
        assertTrue(ui.runOnIdle{hub.containsSecret})
        back()
        ui.onNodeWithContentDescription("下一段日期").performClick()
        ui.waitForIdle()
        assertEquals(day+7,ui.runOnIdle{monday(hub.selectedDay)})
        waitFor("考 · 工程力学")
    }
    @Test fun tabsCalendarAndSettings(){
        tap("课表");tap("日视图")
        assertEquals(1,ui.runOnIdle{hub.scheduleView})
        tap("月视图")
        assertEquals(2,ui.runOnIdle{hub.scheduleView})
        tap("周视图")
        ui.onNodeWithContentDescription("导入课表").performClick()
        waitFor("导入课表");back()
        tap("消息");ui.onNodeWithContentDescription("管理来源").performClick()
        waitFor("系统通知访问")
        assertFalse(app.store.state.value!!.capture.listener)
        back()
        tap("待办");tap("我的")
        tap("消息与提醒")
        assertEquals(Dest.REMINDERS,ui.runOnIdle{hub.page.dest})
        back()
        tap("学期与作息");waitFor("学期与作息")
        assertEquals(Dest.TERM,ui.runOnIdle{hub.page.dest})
    }
    @Test fun addAndCompleteTodo(){
        tap("添待办")
        waitFor("添加待办")
        ui.onAllNodes(hasSetTextAction()).onFirst().performTextInput("准备随堂测验")
        tap("保存")
        ui.waitUntil(10_000){app.store.state.value?.todos?.firstOrNull()?.title=="准备随堂测验"}
        // Return from the editor first. On short screens the lazy list may
        // not compose the task section until it is scrolled into the viewport.
        waitFor("还没有课程")
        ui.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("准备随堂测验"))
        ui.onNodeWithText("准备随堂测验").performScrollTo().assertIsDisplayed()
        ui.onNodeWithContentDescription("完成 准备随堂测验").assertIsDisplayed().performClick()
        ui.waitUntil(8000){app.store.state.value?.todos?.firstOrNull()?.done==true}
        assertEquals(1,app.store.state.value!!.todos.first().completions.size)
    }
    @Test fun monthlyUndoCanBeCancelledAndRestoresTheOriginalSteps(){
        val last=time(parseDay("2027-01-31")!!,1200)
        val t=Todo(title="月末复习",created=now(),due=last,repeat=Repeat.MONTHLY,
            rule=AlertRule(Sound.OFF),steps=listOf(Step("整理笔记",true),Step("复习错题")))
        runBlocking{app.store.update{it.todo(t)}}
        ui.waitUntil(8_000){hub.d.todos.singleOrNull()==t}
        ui.runOnIdle{hub.viewTodo(t.id)}
        waitFor("月末复习")
        ui.onNodeWithText("完成待办").performScrollTo().performClick()
        ui.waitUntil(8_000){app.store.state.value?.todos?.singleOrNull()?.completions?.size==1}
        val next=app.store.state.value!!.todos.single()
        assertTrue(next.steps.none{it.done})
        assertTrue(next.due>last)
        ui.activityRule.scenario.recreate()
        waitFor("撤销上次完成")
        ui.onNodeWithText("撤销上次完成").performScrollTo().performClick()
        waitFor("撤销完成")
        ui.onNodeWithText("同时恢复上次的子任务勾选",substring=true).assertIsDisplayed()
        tap("取消")
        assertEquals(next,app.store.state.value!!.todos.single())
        ui.onNodeWithText("撤销上次完成").performScrollTo().performClick()
        tap("撤销完成")
        ui.waitUntil(8_000){app.store.state.value?.todos?.singleOrNull()?.completions?.isEmpty()==true}
        val original=app.store.state.value!!.todos.single()
        assertEquals(last,original.due)
        assertEquals(t.steps,original.steps)
        assertTrue(original.cycles.isEmpty())
    }
    @Test fun assistantDraftConfirmedAndUpdated(){
        tap("问小伴");waitFor("问理小伴")
        val request="提醒我明天晚上八点交作业。"
        val field=ui.onNode(hasSetTextAction())
        field.performTextInput(request)
        field.assertTextContains(request).performImeAction()
        waitFor("添加待办")
        assertTrue(app.store.state.value!!.todos.isEmpty())
        tap("保存")
        waitFor("问理小伴")
        ui.waitUntil(8000){app.store.state.value?.todos?.size==1}
        val todo=app.store.state.value!!.todos.single()
        assertEquals("交作业",todo.title)
        assertEquals(1200,minute(todo.due))
        val change="把这项任务改成提前两小时响铃。"
        field.performTextInput(change)
        field.assertTextContains(change)
        // A soft keyboard can move the button between pointer down and up.
        // Keep an actual tap as well as the IME action exercised above.
        val send=ui.onNodeWithContentDescription("发送")
        var last=send.fetchSemanticsNode().boundsInRoot
        var since=SystemClock.uptimeMillis()
        ui.waitUntil(5_000){
            val location=send.fetchSemanticsNode().boundsInRoot
            if(location!=last){last=location;since=SystemClock.uptimeMillis()}
            SystemClock.uptimeMillis()-since>=450
        }
        send.assertIsEnabled().assertIsDisplayed().performTouchInput { click() }
        waitFor("核对提醒更改")
        assertEquals(listOf(0),app.store.state.value!!.todos.single().rule?.early)
        tap("更改提醒")
        ui.waitUntil(8000){app.store.state.value?.todos?.singleOrNull()?.rule?.early==listOf(120)}
        assertEquals(Sound.RING,app.store.state.value!!.todos.single().rule?.sound)
    }
    @Test fun manualMessageDedupAndEvidence(){
        val body="软件9901班同学请于明天晚上八点前提交高等数学第一次作业。"
        repeat(2) {
            waitFor("还没有课程")
            ui.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("导消息"))
            ui.onNode(hasText("导消息") and hasClickAction()).performScrollTo().assertIsDisplayed().performClick()
            waitFor("导入消息")
            ui.onAllNodes(hasSetTextAction()).onLast().performTextReplacement(body)
            waitFor("本机分析预览")
            ui.onNodeWithText("保存并查看").performScrollTo().performClick()
            waitFor("消息详情")
            ui.waitUntil(8000){app.store.state.value?.messages?.firstOrNull()?.read==true}
            back()
        }
        val current=app.store.state.value!!
        assertEquals(1,current.messages.size)
        assertEquals(body,current.messages.first().text)
        assertEquals(1,current.stat().merged)
        assertEquals(1,current.todos.size)
        assertEquals(listOf(current.messages.first().id),current.todos.first().sources)
    }
    @Test fun markReviewedAndReopenWithoutChangingTaskOrSchedule(){
        tap("导消息")
        waitFor("导入消息")
        ui.onAllNodes(hasSetTextAction()).onLast().performTextReplacement("下周前完成高数作业，截止时间待定")
        waitFor("本机分析预览")
        ui.onNodeWithText("保存并查看").performScrollTo().performClick()
        waitFor("消息详情")
        ui.onNodeWithText("标记已核对").performScrollTo().performClick()
        ui.waitUntil(8000){app.store.state.value?.messages?.singleOrNull()?.reviewPending==false}
        waitFor("移回待确认")
        back()
        tap("消息");ui.onAllNodes(hasText("待确认") and hasClickAction()).onFirst().performClick()
        waitFor("这里暂无消息")
        tap("全部")
        waitFor("已核对")
        ui.onAllNodesWithText("下周前完成高数作业",substring=true).onFirst().performClick()
        waitFor("消息详情")
        ui.onNodeWithText("移回待确认").performScrollTo().performClick()
        ui.waitUntil(8000){app.store.state.value?.messages?.singleOrNull()?.reviewPending==true}
        val result=app.store.state.value!!
        assertTrue(result.todos.isEmpty())
        assertTrue(result.courses.isEmpty())
        assertEquals(0L,result.messages.single().info.deadline)
    }
    @Test fun readDedicatedCalendarAndOnlyApplyAfterConfirmation(){
        fun seed(mode:Int) {
            val output=shellTest("am broadcast --user 0 -n cn.wutmate.debug.test/cn.wutmate.CalendarFixture --include-stopped-packages --ei fixture $mode")
            assertTrue("Calendar lab fixture $mode",output.contains("result=${100+mode}"))
        }
        try {
            seed(1)
            tap("课表")
            ui.onNodeWithContentDescription("导入课表").performClick()
            tap("掌上吾理课表")
            tap("授权并开启读取")
            tap("继续")
            ui.waitUntil(25_000){(app.store.state.value?.iwut?.lastAttempt?:0)>0}
            val preview=app.store.state.value!!
            assertTrue(preview.iwut.status(),preview.iwut.fresh)
            val rows=preview.iwut.entries
            assertEquals(4,rows.size)
            assertEquals(3,rows.count{it.name=="离散数学测试课"})
            assertEquals(1,rows.count{it.name=="大学物理测试课"})
            assertTrue(rows.all{it.teacher=="测试教师" && it.place=="南湖101"})
            assertEquals(3,rows.map{it.onDay}.distinct().size)
            assertTrue(preview.courses.isEmpty())
            assertTrue(preview.revisions.isEmpty())
            val submit="应用所选变化 · 4 次"
            ui.waitUntil(5000){hub.d.iwut.fresh}
            ui.onNode(hasScrollToIndexAction()).performScrollToNode(hasText(submit))
            ui.onNodeWithText(submit).performScrollTo().performClick()
            waitFor("确认更新")
            assertTrue(app.store.state.value!!.courses.isEmpty())
            tap("确认更新")
            ui.waitUntil(10_000){app.store.state.value?.courses?.size==4}
            val saved=app.store.state.value!!
            assertEquals(0,saved.iwutChanges().size)
            assertEquals(1,saved.revisions.size)
            assertTrue(saved.undo(saved.revisions.single()).courses.isEmpty())
            ui.onNode(hasScrollToIndexAction()).performScrollToIndex(0)
            waitFor("定期检查专用日历")
            ui.onNodeWithText("定期检查专用日历").performScrollTo().performClick()
            tap("关闭")
            ui.waitUntil(8000){app.store.state.value?.iwut==IwutState()}
            assertEquals(4,app.store.state.value!!.courses.size)
        }finally{seed(0)}
    }

    @Test fun schoolCacheOnlyShowsScoresOnDemandAndConfirmsExams(){
        val vault=cn.wutmate.data.Vault(app)
        val key=cn.wutmate.sources.AcademicSync.STORE_KEY
        check(!vault.contains(key))
        val at=now()
        val s=AcademicSnapshot(owner=stableHash("office-user|test-user"),term="2026-2027-1",attempt=at,lessonTime=at,examTime=at,gradeTime=at,
            grades=listOf(SchoolGrade("本地成绩测试","测试分数甲","3","本学期","测试")),
            exams=listOf(Course(name="测试考场安排",onDay=today()+4,exam=true,start=600,end=720)))
        fun findRow(text:String){
            ui.onNode(hasScrollToIndexAction()).performScrollToNode(hasText(text))
            ui.onNodeWithText(text).performScrollTo().assertIsDisplayed()
        }
        try {
            vault.set(key,kotlinx.serialization.json.Json.encodeToString(AcademicSnapshot.serializer(),s))
            runBlocking{app.academic.start()}
            ui.runOnUiThread{hub.open(Dest.ACADEMIC)}
            waitFor("学校账号")
            findRow("一键导入课表和考试")
            val active=s.copy(auto=true,lastCalendarCheck=at,calendarAt=at,calendarSummary="本机匹配教务  课次 0/0 · 考试 1/1\n自动补齐 0 个课次、1 场考试")
            vault.set(key,kotlinx.serialization.json.Json.encodeToString(AcademicSnapshot.serializer(),active))
            runBlocking{app.academic.start()}
            findRow(active.calendarSummary)
            findRow("查看修改记录")
            ui.onNodeWithText("一键导入课表和考试").assertDoesNotExist()
            findRow("自动同步教务");tap("自动同步教务")
            ui.waitUntil(8000){!app.academic.state.value.auto && hub.busy.isBlank()}
            ui.waitForIdle()
            findRow("一键导入课表和考试")
            findRow("自动恢复登录");tap("自动恢复登录")
            ui.waitUntil(8000){!app.academic.state.value.recover && hub.busy.isBlank()}
            ui.waitForIdle()
            tap("自动恢复登录")
            ui.waitUntil(8000){app.academic.state.value.recover && hub.busy.isBlank()}
            ui.waitForIdle()
            findRow("密码自动登录");tap("密码自动登录")
            waitFor("本人学号")
            ui.onNodeWithText("本人学号").performTextInput("test-user")
            ui.onNodeWithText("统一认证密码").performTextInput("fixture-only")
            findRow("同意并加密保存");tap("同意并加密保存")
            ui.waitUntil(8000){app.academic.passwordEnabled.value && hub.page.dest==Dest.ACADEMIC}
            findRow("更新自动登录密码")
            findRow("密码自动登录");tap("密码自动登录")
            waitFor("关闭并删除");tap("关闭并删除")
            ui.waitUntil(8000){!app.academic.passwordEnabled.value}
            findRow("成绩");tap("成绩")
            findRow("查看成绩")
            ui.onNodeWithText("测试分数甲").assertDoesNotExist()
            tap("查看成绩")
            findRow("测试分数甲")
            findRow("考试");tap("考试")
            ui.onNodeWithText("测试分数甲").assertDoesNotExist()
            findRow("加入本机课表 · 1 条")
            tap("加入本机课表 · 1 条")
            waitFor("核对日程")
            assertTrue(app.store.state.value!!.courses.isEmpty())
            tap("确认加入")
            ui.waitUntil(8000){app.store.state.value!!.courses==s.exams}
            findRow("退出并清除教务缓存");tap("退出并清除教务缓存")
            waitFor("退出学校账号");tap("退出")
            ui.waitUntil(8000){!app.academic.state.value.linked}
            assertFalse(vault.contains(key))
            assertEquals(s.exams,app.store.state.value!!.courses)
        }finally{runBlocking{app.academic.clear()}}
    }
    @Test fun gradeStatisticsFollowSemesterAndFreshResults(){
        val key=cn.wutmate.sources.AcademicSync.STORE_KEY
        val vault=cn.wutmate.data.Vault(app)
        check(!vault.contains(key))
        val at=now()
        val a=SchoolGrade("课程甲","90","3","2026-2027-1","必修","A")
        val b=SchoolGrade("课程乙","70","1","2026-2027-2","必修","B")
        fun install(second:SchoolGrade){
            val s=AcademicSnapshot(owner="fixture",term=b.term,gradeTime=at,attempt=at,grades=listOf(a,second))
            vault.set(key,kotlinx.serialization.json.Json.encodeToString(AcademicSnapshot.serializer(),s))
            runBlocking{app.academic.start()}
            ui.waitForIdle()
        }
        try{
            install(b)
            ui.runOnIdle{hub.open(Dest.ACADEMIC,id="stats")}
            waitFor("成绩统计")
            waitFor("3.50")
            waitFor("85.00")
            waitFor("4")
            assertTrue(ui.runOnIdle{hub.containsSecret})
            tap("2026-2027-2")
            waitFor("2.00")
            waitFor("70.00")
            waitFor("1")
            ui.onNodeWithText("课程甲").assertDoesNotExist()
            install(b.copy(result="88"))
            waitFor("3.80")
            waitFor("88.00")
            tap("全部学期")
            waitFor("3.95")
            waitFor("89.50")
            back()
        }finally{runBlocking{app.academic.clear()}}
    }

    @Test fun gradeNotificationOpensProtectedResultsAndCanBeDisabled(){
        val key=cn.wutmate.sources.AcademicSync.STORE_KEY
        val vault=cn.wutmate.data.Vault(app)
        check(!vault.contains(key))
        val line="模拟英语  91 分 · 第一学期"
        val s=AcademicSnapshot(owner="fixture",term="test",gradeHistory=listOf(GradeUpdate(now(),listOf(line))))
        try{
            vault.set(key,kotlinx.serialization.json.Json.encodeToString(AcademicSnapshot.serializer(),s))
            runBlocking{app.academic.start()}
            val target=ui.activity
            val open=android.content.Intent(target,MainActivity::class.java).setAction("cn.wutmate.OPEN")
                .putExtra("ref",cn.wutmate.notify.Notifier.GRADES_REF).putExtra("tab",4)
            val instrumentation=androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
            ui.runOnIdle{
                val launch=target.intent
                try{instrumentation.callActivityOnNewIntent(target,open)}
                finally{target.intent=launch}
            }
            waitFor("出分记录")
            waitFor(line)
            assertTrue(ui.runOnIdle{hub.containsSecret})
            back()
            ui.runOnIdle{hub.open(Dest.ACADEMIC)}
            waitFor("学校账号")
            ui.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("成绩发布通知"))
            ui.onNodeWithText("成绩发布通知").performScrollTo().assertIsDisplayed()
            tap("成绩发布通知")
            ui.waitUntil(8000){!app.academic.state.value.gradeAlerts && hub.busy.isBlank()}
            assertTrue(app.academic.state.value.changeAlerts)
            ui.onNodeWithText(line).assertDoesNotExist()
        }finally{runBlocking{app.academic.clear()}}
    }

    @Test fun officeNotificationOpensProtectedChangeHistory(){
        val key=cn.wutmate.sources.AcademicSync.STORE_KEY
        val vault=cn.wutmate.data.Vault(app)
        check(!vault.contains(key))
        val s=AcademicSnapshot(owner="fixture",term="test",changes=listOf(
            OfficeChanges(now(),"test",listOf("考试 · 测试科目\n考场 东楼 → 西楼"),
                listOf("已补齐课程 · 测试力学\n周二 08:00"),listOf("未导入考试 · 测试化学\n校方尚未安排考试时间"))))
        try{
            vault.set(key,kotlinx.serialization.json.Json.encodeToString(AcademicSnapshot.serializer(),s))
            runBlocking{app.academic.start()}
            val target=ui.activity
            val open=android.content.Intent(target,MainActivity::class.java)
                .setAction("cn.wutmate.OPEN")
                .putExtra("ref",cn.wutmate.notify.Notifier.OFFICE_REF).putExtra("tab",4)
            val instrumentation=androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
            // ActivityScenario tracks lifecycle callbacks by the original launch
            // intent. Restore that identity after onNewIntent queues the route.
            ui.runOnIdle{
                val launch=target.intent
                try{instrumentation.callActivityOnNewIntent(target,open)}
                finally{target.intent=launch}
            }
            waitFor("课表和考试变动")
            waitFor("已补齐课程 · 测试力学")
            assertTrue(ui.runOnIdle{hub.containsSecret})
            for(label in listOf("校方尚未安排考试时间","考场 东楼 → 西楼","查看本机课表")){
                ui.onNode(hasScrollToIndexAction()).performScrollToNode(hasText(label))
                ui.onNodeWithText(label).performScrollTo().assertIsDisplayed()
            }
            tap("查看本机课表")
            waitFor("周视图")
        }finally{runBlocking{app.academic.clear()}}
    }

    @Test fun schoolAccountRequiresConsentAndDoesNotSubscribeOnCancel(){
        tap("我的")
        ui.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("学校账号"))
        tap("学校账号")
        waitFor("武汉理工大学 · 本科教务")
        ui.onNodeWithText("登录学校账号").performScrollTo().performClick()
        waitFor("登录并开启教务同步")
        tap("取消")
        assertEquals(Dest.ACADEMIC,ui.runOnIdle{hub.page.dest})
        assertTrue(ui.runOnIdle{hub.containsSecret})
        assertFalse(app.academic.state.value.linked)
        assertFalse(intranetPage.at(app.store.state.value!!).enabled)
        back()
    }
    @Test fun allSchoolChannelsCanStartAndPauseOffline(){
        tap("消息")
        tap("自动收取学校信息")
        tap("一键订阅全部栏目")
        waitFor("订阅学校信息")
        assertTrue(app.store.state.value!!.webFeeds().isEmpty())
        tap("开启同步")
        ui.waitUntil(8000){app.store.state.value!!.webFeeds().size==campusPages.size}
        val active=app.store.state.value!!.webFeeds()
        assertEquals(45,active.size)
        assertTrue(active.all{it.detailed && it.lastOk==0L})
        ui.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("1 小时"))
        tap("1 小时")
        ui.waitUntil(8000){app.store.state.value!!.capture.webHours==1}
        ui.onNode(hasScrollToIndexAction()).performScrollToIndex(0)
        tap("暂停全部网站同步")
        waitFor("暂停网站同步")
        tap("暂停")
        ui.waitUntil(8000){app.store.state.value!!.webFeeds().isEmpty()}
        assertTrue(app.store.state.value!!.messages.isEmpty())
        assertFalse(app.store.state.value!!.capture.listener)
        assertFalse(app.store.state.value!!.iwut.enabled)
    }

    @Test fun correctedImportSurvivesRecreationUntilConfirmed(){
        tap("课表")
        ui.onNodeWithContentDescription("导入课表").performClick()
        waitFor("导入课表")
        ui.onNode(hasSetTextAction()).performTextReplacement(
            "课程名称\t日期\t开始\t结束\t教室\n代数\t2026-09-08\t08:00\t09:40\t教一楼101")
        ui.onNodeWithText("生成校对清单").performScrollTo().performClick()
        waitFor("导入 1")
        ui.waitUntil(10_000){ui.onAllNodesWithContentDescription("校对此项").fetchSemanticsNodes().isNotEmpty()}
        ui.onNodeWithContentDescription("校对此项").performScrollTo().performClick()
        ui.onNode(hasSetTextAction() and hasText("课程名")).performScrollTo().performTextReplacement("线性代数")
        ui.onNodeWithText("校对完成并勾选").performScrollTo().performClick()
        assertTrue(app.store.state.value!!.courses.isEmpty())
        ui.activityRule.scenario.recreate()
        waitFor("导入 1")
        ui.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("线性代数"))
        ui.onNodeWithText("线性代数").performScrollTo().assertIsDisplayed()
        assertTrue(app.store.state.value!!.courses.isEmpty())
        tap("导入 1")
        waitFor("确认导入课表")
        tap("导入")
        ui.waitUntil(10_000){app.store.state.value?.courses?.singleOrNull()?.name=="线性代数"}
        val c=app.store.state.value!!.courses.single()
        assertEquals(parseDay("2026-09-08"),c.onDay)
        assertEquals("教一楼101",c.place)
        assertEquals(1,app.store.state.value!!.revisions.size)
    }

    @Test fun courseAddedAndShownAcrossRotations(){
        tap("添加")
        waitFor("添加课程")
        ui.onAllNodes(hasSetTextAction()).onFirst().performTextInput("软件测试基础")
        ui.onNodeWithText("保存日程").performScrollTo().performClick()
        ui.waitUntil(10000){app.store.state.value?.courses?.any{it.name=="软件测试基础"}==true}
        ui.activityRule.scenario.recreate()
        ui.waitForIdle()
        tap("课表");tap("日视图")
        waitFor("软件测试基础")
    }
}
