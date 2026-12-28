package cn.wutmate

import android.app.NotificationManager
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.wutmate.domain.*
import cn.wutmate.notify.*
import cn.wutmate.sources.Listener
import cn.wutmate.sources.hasListener
import cn.wutmate.widgets.TasksWidget
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

private fun report(key:String,message:String){
    instrumentation.sendStatus(2,Bundle().apply{putString(key,message)})
}
private suspend fun eventually(label:String,timeout:Long=12_000,fn:()->Boolean) {
    val end=SystemClock.elapsedRealtime()+timeout
    while(!fn()){
        if(SystemClock.elapsedRealtime()>=end)fail(label)
        delay(150)
    }
}
internal fun shellTest(command:String):String {
    isolated()
    return ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command)).use{
        it.bufferedReader().readText()
    }
}

@RunWith(AndroidJUnit4::class)
class DeviceSystemTest {
    @Test fun appWidgetHostReceivesChangesAndPrivacyUpdates()=runBlocking {
        isolated()
        val store=app.store
        val keep=store.load()
        val mgr=AppWidgetManager.getInstance(app)
        lateinit var host:AppWidgetHost
        lateinit var view:AppWidgetHostView
        var id=0
        fun label(key:Int):String? {
            var result:String?=null
            instrumentation.runOnMainSync { result=view.findViewById<TextView>(key)?.text?.toString() }
            return result
        }
        instrumentation.runOnMainSync {host=AppWidgetHost(app,7105)}
        try{
            store.update{Data()}
            instrumentation.runOnMainSync{host.startListening();id=host.allocateAppWidgetId()}
            assertTrue("测试桌面须先获得绑定权限",mgr.bindAppWidgetIdIfAllowed(id,ComponentName(app,TasksWidget::class.java)))
            val provider=requireNotNull(mgr.getAppWidgetInfo(id))
            instrumentation.runOnMainSync{view=host.createView(app,id,provider)}
            eventually("组件未显示空清单"){label(R.id.tile_title)=="今日无待办"}
            val task=Todo(title="核对实验")
            store.update{it.todo(task)}
            eventually("待办没有自动刷新"){label(R.id.tile_0)?.contains(task.title)==true}
            store.update{it.copy(options=Options(hideContent=true))}
            eventually("打开隐藏后仍显示详情"){label(R.id.tile_title)=="理小伴" && label(R.id.tile_0)=="点按查看详情"}
            store.update{it.copy(options=Options(theme=2)).todo(task.toggle())}
            eventually("完成任务后仍显示"){label(R.id.tile_title)=="今日无待办"}
        } finally {
            instrumentation.runOnMainSync {
                if(id>0)host.deleteAppWidgetId(id)
                host.stopListening()
                host.deleteHost()
            }
            store.update{keep}
        }
    }
    @Test fun authorizedGroupOnlyObservationAndRevocation()=runBlocking {
        isolated()
        val store=app.store
        val keep=store.load()
        val pkg="cn.wutmate.debug.test"
        fun post(n:Int){
            val result=shellTest("am broadcast --user 0 -n $pkg/cn.wutmate.NotificationFixture --include-stopped-packages --ei fixture $n")
            assertTrue(result,result.contains("Broadcast completed"))
        }
        val component=ComponentName(app,Listener::class.java).flattenToString()
        val granted=app.hasListener()
        try{
            store.update{Data(capture=Capture(listener=true,observeFrom=now(),contacts=listOf("测试老师")))}
            shellTest("cmd notification allow_listener $component")
            eventually("通知服务未连接",20_000){Listener.connected}
            post(1);post(2);post(3);post(4)
            eventually("未收到群聊元数据"){store.state.value?.observations?.any{it.pkg==pkg}==true}
            delay(500)
            var d=store.load()
            assertEquals(1,d.observations.single{it.pkg==pkg}.count)
            assertTrue(d.messages.isEmpty())
            assertEquals("测试班群",d.observations.single{it.pkg==pkg}.group)
            store.update{it.feed(it.appFeed(pkg).copy(enabled=true))}
            post(5)
            eventually("白名单群聊未入库"){store.state.value?.messages?.size==1}
            d=store.load()
            val notice=d.messages.single()
            assertTrue(notice.text.contains("第5项测试课程"))
            assertTrue(notice.origins.first().name.contains("测试班群"))
            assertTrue(notice.origins.first().name.contains("测试老师"))
            assertEquals(2,d.observations.single{it.pkg==pkg}.count)
            store.update{it.copy(capture=it.capture.copy(listener=false))}
            post(6)
            delay(700)
            assertEquals(1,store.load().messages.size)
            assertEquals(2,store.load().observations.single{it.pkg==pkg}.count)
            shellTest("cmd notification disallow_listener $component")
            eventually("未断开监听"){!app.hasListener()}
        } finally {
            runCatching {post(0)}
            store.update{keep}
            shellTest("cmd notification "+(if(granted)"allow_listener "else "disallow_listener ")+component)
        }
        Unit
    }
}

/** Shell-driven stages for restart and revoked permissions on the dedicated test AVD only. */
@RunWith(AndroidJUnit4::class)
class AlarmSoakTest {
    @Test fun stage()=runBlocking {
        isolated()
        val args=InstrumentationRegistry.getArguments()
        val mode=requireNotNull(args.getString("stage"))
        val store=app.store
        val state=store.load()
        val manager=app.getSystemService(NotificationManager::class.java)
        val marker="isolated-reminder"
        when(mode){
            "arm","fallback","denied"->{
                require(state.todos.all{it.id==marker} && state.messages.isEmpty() && state.courses.isEmpty())
                val delay=args.getString("seconds")?.toLongOrNull()?.coerceIn(10,600)?:80L
                val t=now()
                val task=Todo(id=marker,title="离线调度验证",due=t+delay*1000,created=t,rule=AlertRule(Sound.QUIET,early=listOf(0)))
                val disabled=Channel.entries.associateWith{AlertRule(Sound.OFF)}
                val test=state.copy(todos=listOf(task),reminders=Reminders(defaults=disabled),alarm=AlarmBook())
                store.update{test}
                app.notifier.sync()
                val book=store.load().alarm
                assertEquals(task.due,book.next)
                when(mode){
                    "arm"->{assertTrue(app.canNotify());assertTrue(app.precision());assertEquals("",book.problem)}
                    "fallback"->{assertTrue(app.canNotify());assertFalse(app.precision());assertTrue("非精确" in book.problem)}
                    else->{assertFalse(app.canNotify());assertTrue("通知未开启" in book.problem)}
                }
                report("armed","due=${book.next} now=$t id=${marker.hashCode()} mode=$mode")
            }
            "check"->{
                val task=state.todos.single{it.id==marker}
                val book=state.alarm
                report("delivery","due=${task.due} triggered=${book.trigger} posted=${book.last} sent=${book.sent.size}")
                assertTrue("未收到系统闹钟",book.trigger>=task.due)
                assertTrue("未发送通知",book.last>=task.due)
                assertEquals(1,book.sent.size)
                assertEquals(0L,book.next)
                assertTrue(book.last-task.due<30_000)
            }
            "reset"->{
                require(state.todos.all{it.id==marker})
                store.update{it.copy(todos=emptyList(),reminders=Reminders(),alarm=AlarmBook())}
                app.notifier.sync()
                manager.cancel(marker.hashCode())
            }
            else->fail("未知测试阶段")
        }
        Unit
    }
}
