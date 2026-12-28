package cn.wutmate

import android.graphics.Bitmap
import android.os.Bundle
import android.os.SystemClock
import android.view.WindowManager
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.wutmate.domain.*
import cn.wutmate.ui.*
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.io.File

/** Opt-in emulator-only snapshots. Never insert demonstration content in an installable application. */
@RunWith(AndroidJUnit4::class)
class ScreenWalkTest {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    private lateinit var hub:Hub
    private lateinit var dir:File
    private lateinit var old:Data
    private val args get()=InstrumentationRegistry.getArguments()

    @Before fun before(){
        isolated()
        val set=args.getString("set")?:"regular"
        require(set.matches(Regex("[a-z0-9-]+")))
        dir=File(app.filesDir,"qa/$set").also{it.mkdirs()}
        old=runBlocking{app.store.load()}
        ui.runOnUiThread {hub=ViewModelProvider(ui.activity)[Hub::class.java]}
        ui.waitUntil(20000){hub.ready && hub.unlocked}
    }
    @After fun restore() {
        if(::old.isInitialized)runBlocking {app.store.update{old}}
    }
    private fun sample():Data {
        val today=today()
        val term=Term(monday=monday(today)-7*13)
        val c=Course(name="高等数学",onDay=today,teacher="陈老师",place="教二楼 302",campus="鉴湖校区",start=840,end=940,color=0)
        val lecture=Course(name="程序设计基础",onDay=today,teacher="周老师",place="计算机实验中心",start=970,end=1070,color=1)
        val other=Course(name="大学英语",onDay=today+1,place="教一楼 206",start=480,end=580,color=4)
        val exam=Course(name="线性代数",exam=true,onDay=today+4,start=540,end=660,place="教三楼 101",color=3)
        val courses=listOf(c,lecture,other,exam,Course(name="大学体育",onDay=today-1,start=610,end=700,color=2),
            Course(name="计算机导论",onDay=today+2,start=840,end=940,color=5))
        val tasks=listOf(
            Todo(title="整理数据结构笔记",priority=2,due=time(today,1140),tags=listOf("复习"),steps=listOf(Step("复习栈与队列"),Step("完成例题"))),
            Todo(title="完成英语小组报告",due=time(today,1280),tags=listOf("小组作业")),
            Todo(title="图书馆还书",due=time(today+2,930)))
        val base=Data(term=term,todos=tasks,options=Options(debug=true),memories=listOf(Memory(word="程序设计",note="重点关注课程")))
            .revise("录入本周课程",emptyList(),courses)
        val time=now()-42*MINUTE
        val d=base.ingest("软件9901班同学请在明天晚上八点前提交程序设计基础第二次实验报告。","班级通知 · 测试",time,received=time)
            .ingest("学校图书馆将举办人工智能读书分享会，感兴趣的同学可自愿报名。","读书会 · 测试",time+MINUTE,received=time+MINUTE)
            .ingest("重要通知：明天的大学英语课调课，改至后天上午十点，教室为教一楼 206。","课程群 · 测试",time+5*MINUTE,received=time+5*MINUTE)
        return d.copy(messages=d.messages.map{it.copy(rule=AlertRule(Sound.OFF))})
    }
    private fun load(value:Data) {
        runBlocking{app.store.update{value}}
        ui.waitUntil(12000){hub.d.courses.size==value.courses.size && hub.d.options==value.options && hub.d.todos.size==value.todos.size}
        ui.waitForIdle()
    }
    private fun picture(label:String,route:Route,mode:Int=0) {
        ui.runOnIdle{
            hub.go(0);hub.selectedDay=hub.day;hub.todoDay=hub.day
            hub.scheduleView=mode;hub.todoView=mode
            if(route.dest.ordinal<5)hub.go(route.dest.ordinal)else hub.push(route)
        }
        ui.waitForIdle()
        ui.mainClock.advanceTimeBy(450)
        ui.waitForIdle()
        assertEquals(route.dest,ui.runOnIdle{hub.page.dest})
        val secure=ui.runOnIdle{ui.activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE !=0}
        if(secure) {
            assertTrue(ui.onAllNodes(hasAnyAncestor(isRoot())).fetchSemanticsNodes().isNotEmpty())
            instrumentation.sendStatus(2,Bundle().apply{putString("protectedPage",label)})
            return
        }
        if(route.dest==Dest.MODELS)ui.waitUntil(10_000) {
            ui.onAllNodesWithText("正在核对模型所需空间",substring=true).fetchSemanticsNodes().isEmpty()
        }
        SystemClock.sleep(200)
        val image=requireNotNull(instrumentation.uiAutomation.takeScreenshot())
        try {
            File(dir,"$label.png").outputStream().use {assertTrue(image.compress(Bitmap.CompressFormat.PNG,100,it))}
        }finally{image.recycle()}
    }
    @Test fun walkAllPages(){
        val theme=args.getString("theme")?.toIntOrNull()?:1
        val range=args.getString("range")?:"all"
        if(range!="secondary"){
            load(Data(options=Options(theme=theme)))
            picture("00-empty",Route(Dest.HOME))
            picture("00-chat",Route(Dest.CHAT))
        }
        val fresh=sample()
        val d=fresh.copy(options=fresh.options.copy(theme=theme))
        load(d)
        val c=d.courses.first()
        val t=d.todos.first()
        val n=d.messages.first()
        if(range!="secondary"){
            picture("01-home",Route(Dest.HOME))
            picture("02-week",Route(Dest.SCHEDULE))
            picture("03-day",Route(Dest.SCHEDULE),1)
            picture("04-month",Route(Dest.SCHEDULE),2)
            picture("05-messages",Route(Dest.MESSAGES))
            picture("06-todos",Route(Dest.TODOS))
            picture("07-me",Route(Dest.ME))
            picture("08-brief",Route(Dest.BRIEF))
            picture("09-reminders",Route(Dest.REMINDERS))
            picture("10-message",Route(Dest.NOTICE,n.id))
            picture("11-course",Route(Dest.COURSE_INFO,c.id))
            picture("12-alert",Route(Dest.ALERT,"default:TASK"))
        }
        if(range!="primary"){
            val routes=listOf(Route(Dest.COURSE),Route(Dest.ADJUST,c.id),Route(Dest.HISTORY),Route(Dest.TERM),
                Route(Dest.HOLIDAY),Route(Dest.FREE),Route(Dest.IMPORT_COURSES),Route(Dest.EDIT_TODO,t.id),
                Route(Dest.TODO_DETAIL,t.id),Route(Dest.ADD_NOTICE),Route(Dest.SOURCES),Route(Dest.DISCOVERY),
                Route(Dest.FEEDS),Route(Dest.QUIET),Route(Dest.STATUS),Route(Dest.MODELS),Route(Dest.PROFILE),
                Route(Dest.MEMORIES),Route(Dest.SETTINGS),Route(Dest.PERFORMANCE),Route(Dest.DIAGNOSTICS),Route(Dest.ABOUT),
                Route(Dest.PRIVACY),Route(Dest.API),Route(Dest.SYNC_MAIL))
            for((i,r)in routes.withIndex()) picture("${13+i}-"+r.dest.name.lowercase(),r)
            picture("38-todo-month",Route(Dest.TODOS),4)
            picture("39-exam",Route(Dest.COURSE_INFO,d.courses.first{it.exam}.id))
            val question="明天下午有空吗？"
            val answer=d.answer(question)
            load(d.log(Turn(user=true,text=question)).log(Turn(user=false,text=answer.text,links=answer.refs)))
            ui.waitUntil(10000){hub.d.chat.isNotEmpty()}
            picture("40-chat",Route(Dest.CHAT))
            picture("41-iwut",Route(Dest.IWUT))
        }
    }
}
