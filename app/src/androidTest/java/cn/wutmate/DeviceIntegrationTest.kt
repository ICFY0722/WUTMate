package cn.wutmate

import android.app.Notification
import android.app.NotificationManager
import android.appwidget.AppWidgetManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.webkit.*
import android.widget.FrameLayout
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkManager
import androidx.work.WorkInfo
import cn.wutmate.sources.Jobs
import cn.wutmate.ai.*
import cn.wutmate.domain.*
import cn.wutmate.notify.*
import cn.wutmate.widgets.Widgets
import kotlinx.coroutines.*
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.net.InetAddress
import java.util.concurrent.TimeUnit

private suspend fun awaitCondition(timeout:Long=6000,predicate:()->Boolean) {
    val start=SystemClock.elapsedRealtime()
    while(!predicate()){
        if(SystemClock.elapsedRealtime()-start>timeout)fail("等待系统反馈超时")
        delay(120)
    }
}

@RunWith(AndroidJUnit4::class)
class DeviceIntegrationTest {
    @Test fun schoolApplicationsUseJsonAndVerifyIdentityOffline()=runBlocking<Unit>{
        isolated()
        val roleCount=java.util.concurrent.atomic.AtomicInteger()
        val identityCount=java.util.concurrent.atomic.AtomicInteger()
        val portal=cn.wutmate.sources.OfficePortal(app,true){ctx->
            object:WebView(ctx){
                override fun loadUrl(url:String){
                    val original=webViewClient
                    webViewClient=object:WebViewClient(){
                        override fun onPageStarted(v:WebView,u:String,b:Bitmap?)=original.onPageStarted(v,u,b)
                        override fun onPageFinished(v:WebView,u:String)=original.onPageFinished(v,u)
                        override fun shouldInterceptRequest(v:WebView,r:WebResourceRequest):WebResourceResponse{
                            val text=when{
                                r.isForMainFrame->"""<!doctype html><script>
                                  window.CACHE_DQXNXQ={XNXQDM:'2026-2027-1'};
                                  window.jQuery={jwAjax:o=>o.success({arranged:[],notArranged:[{KCM:'待排'}]})};
                                  </script>"""
                                r.url.path!!.endsWith("currentUser.do")->{
                                    identityCount.incrementAndGet()
                                    """{"datas":{"userId":"lab-only","welcomeInfo":{"xnxqdm":"2026-2027-1"}}}"""
                                }
                                r.url.path!!.endsWith("changeAppRole.do")->{roleCount.incrementAndGet();"{}"}
                                r.url.path!!.endsWith("cxxskcb.do")->"""{"timetableOk":true}"""
                                r.url.path!!.endsWith("cxxljc.do")->"""{"calendarOk":true}"""
                                else->"{}"
                            }
                            return WebResourceResponse(if(r.isForMainFrame)"text/html" else "application/json","utf-8",text.byteInputStream())
                        }
                    }
                    val target=if(url==cn.wutmate.sources.EXAM_LOGIN){
                        android.net.Uri.parse(url).getQueryParameter("service")!!.also{
                            check(cn.wutmate.sources.officialPage(it,true) && it.endsWith("#/wdks"))
                        }
                    }else url
                    super.loadUrl(target)
                }
            }
        }
        suspend fun read(api:OfficeApi)=portal.read(api,"2026-2027-1","lab-only")
        assertTrue("timetableOk" in read(OfficeApi.LESSONS))
        assertTrue("calendarOk" in read(OfficeApi.TERM))
        assertTrue("arranged" in read(OfficeApi.EXAMS))
        assertEquals(1,roleCount.get())
        assertEquals(5,identityCount.get())
    }

    @Test fun isolatedWebViewSingleSubmitAndChallengeHandoff()=runBlocking<Unit>{
        isolated()
        // No networking. Intercept all loads locally, including navigations and icons.
        suspend fun runPage(action:String,expected:SignInResult,initial:String=""){
            val html="""<!doctype html><meta charset="UTF-8">
                <form id="loginForm"><input id="un"><input id="pd" type="password">
                <div id="errormsghide"></div><button type="button" id="index_login_btn">登录</button></form>
                $initial
                <script>
                let calls=0;
                document.getElementById("index_login_btn").onclick=()=>{
                    if(++calls!==1 || document.getElementById('un').value!=='lab-user' ||
                       document.getElementById('pd').value!=='模拟内容&%')return;
                    $action
                };
                </script>"""
            val engine=cn.wutmate.sources.SchoolSignIn(app){ctx->
                object:android.webkit.WebView(ctx){
                    override fun loadUrl(url:String){
                        check(url==OFFICE_LOGIN)
                        val delegate=webViewClient
                        webViewClient=object:WebViewClient(){
                            override fun shouldInterceptRequest(view:WebView,r:WebResourceRequest):WebResourceResponse{
                                val body=when(r.url.toString()){
                                    OFFICE_LOGIN->html
                                    OFFICE_HOME->"<p>ok</p>"
                                    else->""
                                }
                                return WebResourceResponse("text/html","UTF-8",body.byteInputStream())
                            }
                            override fun onPageStarted(v:WebView,u:String,b:Bitmap?)=delegate.onPageStarted(v,u,b)
                            override fun onPageFinished(v:WebView,u:String)=delegate.onPageFinished(v,u)
                            override fun shouldOverrideUrlLoading(v:WebView,r:WebResourceRequest)=delegate.shouldOverrideUrlLoading(v,r)
                        }
                        super.loadUrl(url)
                    }
                }
            }
            var attempts=0
            try{
                val actual=withTimeout(18_000){engine.signIn{
                    attempts++
                    SchoolGrant("lab-user","模拟内容&%")
                }}
                assertEquals(expected,actual)
                assertEquals(1,attempts)
                if(actual==SignInResult.CHALLENGE_REQUIRED)withContext(Dispatchers.Main){
                    val waiting=engine.take(app)
                    assertNotNull(waiting)
                    assertNull(engine.take(app))
                    waiting!!.destroy()
                }
            }finally{withContext(Dispatchers.Main){engine.discard()}}
        }
        runPage("location.href='$OFFICE_HOME'",SignInResult.SIGNED_IN)
        runPage("document.getElementById('errormsghide').textContent='密码错误'",SignInResult.REJECTED_PASSWORD)
        runPage("document.body.innerHTML='<input id=PM1>'",SignInResult.CHALLENGE_REQUIRED)
        runPage("location.href='$OFFICE_HOME'",SignInResult.CHALLENGE_REQUIRED,"<input id='captcha'>")
    }

    @Test fun automaticAuditRepairsMissingMeetingsInStorageOnlyOnce()=runBlocking<Unit>{
        isolated()
        val saved=app.store.load()
        val sync=cn.wutmate.sources.AcademicSync(app)
        val a=Course(id="jw_audit_course",name="模拟课次",onDay=today()+2)
        val b=Course(id="jw_audit_exam",name="模拟考试",onDay=today()+8,exam=true)
        try{
            app.store.update{Data()}
            val slots=Data().term.slots
            val first=AcademicSnapshot(owner="fixture",term="test",auto=true,attempt=10,lessonTime=10,
                examTime=10,lessons=listOf(a),exams=listOf(b))
            val before=sync.commitCalendar(AcademicSnapshot(),first,slots,false)
            app.store.update{it.copy(courses=emptyList())}
            assertTrue(before.needsCalendarRepair(app.store.load()))
            val next=before.copy(attempt=20,lessonTime=20,examTime=20)
            val fixed=sync.commitCalendar(before,next,slots,false)
            assertTrue("自动补齐 1 个课次、1 场考试" in fixed.calendarSummary)
            sync.commitCalendar(fixed,fixed,slots,false)
            val result=app.store.load()
            assertEquals(setOf(a,b),result.courses.toSet())
            assertEquals(2,result.revisions.size)
            app.store.update{it.revise("删除",listOf(b),emptyList())}
            sync.commitCalendar(fixed,fixed,slots,false)
            assertEquals(listOf(a),app.store.load().courses)
        }finally{app.store.update{saved}}
    }

    @Test fun schoolLoginAndBackgroundMergeShareThePersistentCalendar()=runBlocking<Unit>{
        isolated()
        val saved=app.store.load()
        val sync=cn.wutmate.sources.AcademicSync(app)
        val slots=Data().term.slots
        val a=Course(id="jw_lesson",name="测试课次",onDay=today()+1)
        val b=Course(id="jw_exam",name="测试考试",onDay=today()+7,exam=true)
        try{
            app.store.update{Data()}
            val first=AcademicSnapshot(owner="fixture",term="test",auto=true,attempt=10,lessonTime=10,
                examTime=10,lessons=listOf(a),exams=listOf(b))
            val imported=sync.commitCalendar(AcademicSnapshot(),first,slots,false)
            assertEquals(2,app.store.load().courses.size)
            val next=imported.copy(attempt=20,examTime=20,exams=listOf(b.copy(id="jw_move",place="新考场")))
            val changed=sync.commitCalendar(imported,next,slots,false)
            sync.commitCalendar(changed,changed,slots,false)
            val result=app.store.load()
            assertEquals(2,result.revisions.size)
            assertEquals(b.copy(place="新考场"),result.courses.single{it.exam})
            assertTrue(a in result.courses)
        }finally{app.store.update{saved}}
    }

    @Test fun gradeNoticesShowMarksAndRespectAccountAndPrivacySettings()=runBlocking<Unit>{
        isolated()
        val sync=cn.wutmate.sources.AcademicSync(app)
        val manager=app.getSystemService(NotificationManager::class.java)
        val vault=cn.wutmate.data.Vault(app)
        val saved=app.store.load()
        check(!vault.contains(cn.wutmate.sources.AcademicSync.STORE_KEY))
        fun active(ref:String)=manager.activeNotifications.firstOrNull{it.id==ref.hashCode()}?.notification
        fun grade()=active(Notifier.GRADES_REF)
        fun text()=grade()?.extras?.getCharSequence(Notification.EXTRA_BIG_TEXT).toString()
        val at=now()
        val course=SchoolGrade("模拟力学","待发布","2","第一学期","必修")
        val lesson=Course(id="jw_lab",name="实验课",onDay=today()+1)
        suspend fun update(old:AcademicSnapshot,score:String):AcademicSnapshot{
            val t=old.attempt+1
            return sync.publishCalendar(old,old.copy(attempt=t,gradeTime=t,grades=listOf(course.copy(result=score))))
        }
        try{
            app.store.update{Data()}
            app.notifier.dismissAcademic()
            val first=sync.publishCalendar(AcademicSnapshot(),AcademicSnapshot(owner="lab",term="test",
                attempt=at,gradeTime=at,lessonTime=at,grades=listOf(course)))
            assertNull(grade())
            val result=sync.publishCalendar(first,first.copy(attempt=at+1,gradeTime=at+1,lessonTime=at+1,
                lessons=listOf(lesson),grades=listOf(course.copy(result="87.5"))))
            awaitCondition{grade()!=null && active(Notifier.OFFICE_REF)!=null}
            assertTrue("模拟力学" in text() && "87.5 分" in text())
            assertEquals(Notification.VISIBILITY_SECRET,grade()?.visibility)
            assertNotNull(grade()?.contentIntent)
            assertFalse(app.getSharedPreferences("secure.local",0).all.values.joinToString().contains("模拟力学"))
            sync.changeAlerts(false)
            awaitCondition{active(Notifier.OFFICE_REF)==null}
            assertNotNull(grade())
            app.notifier.dismissGrades()
            awaitCondition{grade()==null}
            val same=update(result,"87.50")
            delay(300)
            assertNull(grade())
            val correction=update(same,"89")
            awaitCondition{"更正 87.5 分 → 89 分" in text()}
            app.store.update{it.copy(options=Options(hideContent=true))}
            val hidden=update(correction,"90")
            awaitCondition{text()=="打开应用查看详情"}
            sync.gradeAlerts(false)
            awaitCondition{grade()==null}
            val off=update(hidden.copy(gradeAlerts=false),"91")
            delay(300)
            assertNull(grade())
            val restarted=cn.wutmate.sources.AcademicSync(app)
            restarted.start()
            assertFalse(restarted.state.value.gradeAlerts)
            assertEquals(off.gradeHistory,restarted.state.value.gradeHistory)
            assertEquals(4,off.gradeHistory.size)
        }finally{
            sync.clear()
            app.store.update{saved}
        }
    }

    @Test fun repairNotificationNamesMeetingsAndReasonsWithoutReplay()=runBlocking<Unit>{
        isolated()
        val sync=cn.wutmate.sources.AcademicSync(app)
        val manager=app.getSystemService(NotificationManager::class.java)
        val vault=cn.wutmate.data.Vault(app)
        val saved=app.store.load()
        check(!vault.contains(cn.wutmate.sources.AcademicSync.STORE_KEY))
        val at=now()
        val course=Course(id="jw_class",name="模拟力学",onDay=today()+1,place="北楼")
        val exam=Course(id="jw_exam",name="模拟英语",exam=true,onDay=today()+7,place="东楼",memo="考试 · 座位 23")
        fun notice()=manager.activeNotifications.firstOrNull{it.id==Notifier.OFFICE_REF.hashCode()}?.notification
        suspend fun poll(before:AcademicSnapshot,t:Long):AcademicSnapshot{
            val next=before.copy(attempt=t,lessonTime=t,examTime=t)
            return sync.publishCalendar(before,sync.commitCalendar(before,next,Data().term.slots,false))
        }
        try{
            app.store.update{Data()}
            app.notifier.dismissAcademic()
            val source=AcademicSnapshot(owner="fixture",auto=true,term="test",lessons=listOf(course),exams=listOf(exam),
                attempt=at,lessonTime=at,examTime=at)
            val first=sync.commitCalendar(AcademicSnapshot(),source,Data().term.slots,false)
            app.store.update{it.copy(courses=emptyList())}
            val posted=poll(first.copy(unscheduled=listOf("模拟化学")),at+1)
            awaitCondition{notice()!=null}
            val n=checkNotNull(notice())
            val body=n.extras.getCharSequence(Notification.EXTRA_BIG_TEXT).toString()
            for(part in listOf("已补齐课程 · 模拟力学","已补齐考试 · 模拟英语","座位 23","北楼","模拟化学","尚未安排"))
                assertTrue(part,part in body)
            assertEquals(Notification.VISIBILITY_SECRET,n.visibility)
            assertNotNull(n.contentIntent)
            app.notifier.dismissSchedule()
            awaitCondition{notice()==null}
            val same=poll(posted,at+2)
            assertEquals(posted.changes,same.changes)
            delay(250)
            assertNull(notice())
            app.store.update{it.copy(courses=emptyList(),options=Options(hideContent=true))}
            val hidden=poll(same,at+3)
            awaitCondition{notice()!=null}
            assertEquals("打开应用查看详情",notice()!!.extras.getCharSequence(Notification.EXTRA_BIG_TEXT).toString())
            sync.changeAlerts(false)
            awaitCondition{notice()==null}
            app.store.update{it.copy(courses=emptyList())}
            val quiet=poll(hidden.copy(changeAlerts=false),at+4)
            assertEquals(3,quiet.changes.size)
            delay(250)
            assertNull(notice())
        }finally{sync.clear();app.store.update{saved}}
    }

    @Test fun schoolChangesPostDetailsOnceAndRespectPrivacy()=runBlocking<Unit>{
        isolated()
        val sync=cn.wutmate.sources.AcademicSync(app)
        val manager=app.getSystemService(NotificationManager::class.java)
        val vault=cn.wutmate.data.Vault(app)
        val saved=app.store.load()
        check(!vault.contains(cn.wutmate.sources.AcademicSync.STORE_KEY))
        val at=now()
        val initial=Course(id="jw_fixture",name="模拟考试",onDay=today()+9,place="旧考场",exam=true)
        fun state(t:Long,c:Course)=AcademicSnapshot(owner="fixture",term="test",attempt=t,examTime=t,exams=listOf(c))
        fun notice()=manager.activeNotifications.firstOrNull{it.id==Notifier.OFFICE_REF.hashCode()}?.notification
        try{
            app.store.update{Data()}
            app.notifier.dismissAcademic()
            val first=sync.publishCalendar(AcademicSnapshot(),state(at,initial))
            assertTrue(first.changes.isEmpty())
            val moved=initial.copy(id="jw_moved",place="新考场",memo="本科教务考试 · 座位 18")
            val next=sync.publishCalendar(first,state(at+1,moved))
            awaitCondition{notice()!=null}
            val n=checkNotNull(notice())
            val text=n.extras.getCharSequence(Notification.EXTRA_BIG_TEXT).toString()
            assertTrue("旧考场 → 新考场" in text && "座位 未公布 → 18" in text)
            assertEquals(Notification.VISIBILITY_SECRET,n.visibility)
            assertNotNull(n.contentIntent)
            assertEquals(1,next.changes.size)
            app.notifier.dismissAcademic()
            awaitCondition{notice()==null}
            val repeated=sync.publishCalendar(next,next.copy(attempt=at+2,examTime=at+2))
            delay(300)
            assertNull(notice())
            val reopened=cn.wutmate.sources.AcademicSync(app)
            reopened.start()
            assertEquals(next.changes,reopened.state.value.changes)
            app.store.update{it.copy(options=Options(hideContent=true))}
            val hidden=sync.publishCalendar(repeated,state(at+3,initial))
            awaitCondition{notice()!=null}
            val redacted=checkNotNull(notice()).extras.getCharSequence(Notification.EXTRA_BIG_TEXT).toString()
            assertEquals("打开应用查看详情",redacted)
            sync.changeAlerts(false)
            awaitCondition{notice()==null}
            val off=sync.publishCalendar(hidden,state(at+4,moved).copy(changeAlerts=false))
            assertEquals(3,off.changes.size)
            delay(300)
            assertNull(notice())
        }finally{
            sync.clear()
            app.store.update{saved}
        }
    }

    @Test fun encryptedOfficeCacheReopensPausesAndClears()=runBlocking<Unit>{
        isolated()
        val vault=cn.wutmate.data.Vault(app)
        val key=cn.wutmate.sources.AcademicSync.STORE_KEY
        check(!vault.contains(key))
        val saved=AcademicSnapshot(owner=stableHash("office-user|lab-only"),term="2026-2027-1",grades=listOf(
            SchoolGrade("测试成绩条目","优秀","2","第一学期","测试")
        ))
        val sync=cn.wutmate.sources.AcademicSync(app)
        try{
            vault.set(key,kotlinx.serialization.json.Json.encodeToString(AcademicSnapshot.serializer(),saved))
            sync.start()
            assertEquals(saved,sync.state.value)
            assertFalse(sync.passwordEnabled.value)
            assertTrue(runCatching{sync.password("other-user","仅测试")}.isFailure)
            sync.password("lab-only","模拟内容不可明文")
            assertTrue(sync.passwordEnabled.value)
            val restarted=cn.wutmate.sources.AcademicSync(app)
            restarted.start()
            assertTrue(restarted.passwordEnabled.value)
            assertFalse(app.store.load().snapshot(now()).toString().contains("模拟内容不可明文"))
            val raw=app.getSharedPreferences("secure.local",0).all.values.joinToString()
            assertFalse(raw.contains("测试成绩条目"))
            assertFalse(raw.contains("lab-only"))
            assertFalse(raw.contains("模拟内容不可明文"))
            assertTrue(sync.state.value.recover)
            sync.recovery(false)
            assertFalse(vault.contains(GRANT_KEY))
            val paused=cn.wutmate.sources.AcademicSync(app)
            paused.start()
            assertFalse(paused.state.value.recover)
            sync.recovery(true)
            sync.automatic(true)
            assertTrue(sync.state.value.auto)
            sync.automatic(false)
            val reopened=cn.wutmate.sources.AcademicSync(app)
            reopened.start()
            assertEquals(saved,reopened.state.value)
            sync.password("lab-only","仅测试")
            assertFalse(app.store.load().snapshot(now()).toString().contains("测试成绩条目"))
        }finally{
            sync.clear()
        }
        assertFalse(vault.contains(key))
        assertFalse(vault.contains(GRANT_KEY))
        assertFalse(sync.state.value.linked)
    }
    @Test fun offlineSchoolRetryIsUniquePersistentAndCancellable()=runBlocking<Unit>{
        isolated()
        val wm=WorkManager.getInstance(app)
        val sync=app.academic
        val key=cn.wutmate.sources.AcademicSync.STORE_KEY
        val vault=cn.wutmate.data.Vault(app)
        check(!vault.contains(key))
        fun pending()=wm.getWorkInfosForUniqueWork(cn.wutmate.sources.AcademicSync.RETRY)
            .get(4,TimeUnit.SECONDS).filter{!it.state.isFinished}
        try{
            val at=now()
            val saved=AcademicSnapshot(owner="fixture",auto=true,term="test",attempt=at,lastCalendarCheck=at,
                lessonTime=at,examTime=at,timetableRevision=4)
            vault.set(key,kotlinx.serialization.json.Json.encodeToString(AcademicSnapshot.serializer(),saved))
            sync.start()
            assertFalse(sync.state.value.hasCalendarBacklog())
            sync.refresh()
            assertTrue(sync.state.value.waitingForNetwork)
            awaitCondition{pending().size==1}
            val job=pending().single()
            assertEquals(WorkInfo.State.ENQUEUED,job.state)
            assertEquals(androidx.work.NetworkType.CONNECTED,job.constraints.requiredNetworkType)
            sync.start()
            sync.refresh()
            assertTrue(sync.state.value.waitingForNetwork)
            assertEquals(job.id,pending().single().id)
            sync.automatic(false)
            awaitCondition{pending().isEmpty()}
            assertFalse(sync.state.value.retryAllowed())
        }finally{sync.clear()}
    }

    @Test fun shortReconnectCoalescesAndPauseCancelsThePendingCampusRead()=runBlocking<Unit> {
        isolated()
        val old=app.store.load()
        check(old.webFeeds().isEmpty())
        val wm=WorkManager.getInstance(app)
        fun work()=wm.getWorkInfosForUniqueWork(Jobs.ARRIVAL).get(4,TimeUnit.SECONDS)
            .filter{!it.state.isFinished}
        try {
            val portal=intranetPage
            val other=campusPages.first()
            val data=Data().subscribe(listOf(portal,other),true)
            val f=portal.at(data).copy(lastAttempt=now(),failure="等待校园网")
            app.store.update{data.feed(f)}
            repeat(2){Jobs.scheduleArrival(app,f,true)}
            awaitCondition{work().size==1}
            assertEquals(WorkInfo.State.ENQUEUED,work().single().state)
            app.store.update{it.subscribe(listOf(portal),false)}
            awaitCondition{work().isEmpty()}
            assertEquals(other.feed().id,app.store.load().webFeeds().single().id)
            assertTrue(app.store.load().messages.isEmpty())
        } finally {app.store.update{old}}
    }
    @Test fun renderAllWidgetProvidersSizesAndPrivacy(){
        val day=today()
        val time=time(day,7*60)
        val data=Data(courses=listOf(Course(name="数据结构",start=480,end=550,onDay=day,place="教二楼",teacher="测试教师"),
            Course(name="算法考试",onDay=day+3,exam=true)),todos=listOf(Todo(title="复习提纲",due=time+200*MINUTE)))
        val kinds=TileKind.entries
        val providers=AppWidgetManager.getInstance(app).installedProviders.filter{it.provider.packageName==app.packageName}
        assertEquals(5,providers.size)
        val capture=InstrumentationRegistry.getArguments().getString("pictures")=="yes"
        if(capture)isolated()
        instrumentation.runOnMainSync {
            val density=app.resources.displayMetrics.density
            for(theme in 1..2)for(size in 0..2){
                val w=(listOf(140,216,274)[size]*density).toInt()
                val h=(listOf(103,136,192)[size]*density).toInt()
                val image=if(capture)Bitmap.createBitmap(w,h*kinds.size,Bitmap.Config.ARGB_8888)else null
                val canvas=image?.let{Canvas(it)}
                for(kind in kinds)for(hidden in listOf(false,true)){
                    val state=data.copy(options=Options(theme=theme,hideContent=hidden))
                    val expected=state.tile(kind,time,size)
                    val v=Widgets.view(app,state,kind,size,10000+kind.ordinal,time).apply(app,FrameLayout(app))
                    v.measure(View.MeasureSpec.makeMeasureSpec(w,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(h,View.MeasureSpec.EXACTLY))
                    v.layout(0,0,w,h)
                    val icon=v.findViewById<android.widget.ImageView>(R.id.tile_icon)
                    assertNotNull(icon.drawable)
                    assertTrue(icon.visibility==View.VISIBLE && icon.width>0 && icon.height>0)
                    assertTrue(icon.right<=v.findViewById<TextView>(R.id.tile_type).left)
                    assertEquals(expected.headline,v.findViewById<TextView>(R.id.tile_title).text)
                    val sub=v.findViewById<TextView>(R.id.tile_0)
                    assertEquals(expected.lines.first(),sub.text)
                    assertTrue(sub.bottom<=h)
                    if(hidden)assertFalse(v.contentDescription.toString().anyOf("数据结构","教二楼","算法考试","复习提纲"))
                    if(canvas!=null && !hidden){
                        v.draw(canvas)
                        canvas.translate(0f,h.toFloat())
                    }
                }
                if(image!=null){
                    val dir=File(app.filesDir,"qa").also{it.mkdirs()}
                    File(dir,"widgets-$theme-$size.png").outputStream().use {image.compress(Bitmap.CompressFormat.PNG,100,it)}
                    image.recycle()
                }
            }
        }
    }
    @Test fun localServerApiListsRedactsRetriesAndNeverForwardsKey()=runBlocking {
        isolated()
        val store=app.store
        val keep=store.load()
        val server=MockWebServer()
        try{
            server.start(InetAddress.getByName("127.0.0.1"),0)
            val v=Api(provider=OLLAMA,url="http://127.0.0.1:${server.port}",model="test-model",fallback="test-backup",retry=0)
            server.enqueue(MockResponse().setBody("""{"data":[{"id":"test-model"}]}"""))
            val list=ApiEngine.models(app,v,newId())
            assertEquals(listOf("test-model"),list)
            val req=server.takeRequest(5,TimeUnit.SECONDS)!!
            assertEquals("/v1/models",req.path)
            assertNull(req.getHeader("Authorization"))
            store.update{it.copy(ai=Intelligence(mode=Mode.REMOTE,api=v,granted=setOf(Operation.CHAT)))}
            assertTrue(runCatching{infer(app,RequestText("test","test",Operation.EXTRACT))}.isFailure)
            assertEquals(1,server.requestCount)
            server.enqueue(MockResponse().setResponseCode(404))
            server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"content":"回复"}}],"usage":{"prompt_tokens":10,"completion_tokens":2}}"""))
            val c=infer(app,RequestText("测试接口","测试 12345678901 person@example.org",Operation.CHAT))
            assertEquals("回复",c.text)
            assertEquals(10,c.input)
            assertEquals(2,c.output)
            assertEquals(3,server.requestCount)
            repeat(2){idx->
                val q=server.takeRequest(5,TimeUnit.SECONDS)!!
                assertNull(q.getHeader("Authorization"))
                val body=q.body.readUtf8()
                assertTrue(if(idx==0)"test-model" in body else "test-backup" in body)
                assertFalse(body.contains("person@example.org")||body.contains("12345678901"))
            }
            assertEquals(keep.stat().tokens+12,store.load().stat().tokens)
            server.enqueue(MockResponse().setResponseCode(302).setHeader("Location",v.url+"/new"))
            assertTrue(runCatching {ApiEngine.models(app,v,newId())}.isFailure)
            assertEquals(4,server.requestCount)
        }finally {
            server.shutdown()
            store.update{keep}
        }
    }
    @Test fun localAlarmActionsPrivacyAndReschedule()=runBlocking {
        isolated()
        assertTrue("测试设备需授权发通知",app.canNotify())
        val store=app.store
        val old=store.load()
        val manager=app.getSystemService(NotificationManager::class.java)
        val t=Todo(title="隔离提醒测试",due=now()+25*MINUTE,rule=AlertRule(sound=Sound.QUIET,immediate=true,early=listOf(5)))
        fun notification()=manager.activeNotifications.firstOrNull{it.id==t.id.hashCode()}?.notification
        try{
            store.update{Data(todos=listOf(t),options=Options(hideContent=true))}
            app.notifier.sync()
            awaitCondition{notification()!=null}
            val first=notification()!!
            assertEquals("理小伴 · ${Channel.TASK.label}",first.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString())
            assertEquals("打开应用查看详情",first.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString())
            assertEquals(3,first.actions.size)
            assertEquals(t.due-5*MINUTE,store.load().alarm.next)
            first.actions.first().actionIntent.send()
            awaitCondition {store.state.value?.alarm?.snoozed?.any{it.ref==t.id}==true}
            val next=store.update { it.todo(t.postpone(1)) }
            app.notifier.sync()
            assertTrue(store.load().alarm.snoozed.none{it.ref==t.id})
            assertFalse(next.alerts(now()).any{it.at==t.due-5*MINUTE})
            assertTrue(next.alerts(now()).none{ it.ref==t.id && it.at<=now() })
            awaitCondition { notification()==null }
            // An action may already be in flight when its owner is changed.
            first.actions.single { it.title=="完成" }.actionIntent.send()
            delay(400)
            assertFalse(store.load().todos.single().done)
            assertTrue(store.load().alarm.snoozed.isEmpty())
            val new=Todo(title="快捷完成测试",due=now()+20*MINUTE,rule=AlertRule(sound=Sound.QUIET,immediate=true,early=listOf(5)))
            store.update{Data(todos=listOf(new))}
            app.notifier.sync()
            awaitCondition{manager.activeNotifications.any{it.id==new.id.hashCode()}}
            val current=manager.activeNotifications.first{it.id==new.id.hashCode()}.notification
            current.actions.single{it.title=="完成"}.actionIntent.send()
            awaitCondition{store.state.value?.todos?.singleOrNull()?.done==true}
            assertFalse(store.load().alerts(now()).any{it.ref==new.id})
            val policy=AlertRule(sound=Sound.QUIET,immediate=true)
            val visible=Todo(title="仅供通知隐私验证",due=now()+MINUTE)
            store.update{Data(todos=listOf(visible),reminders=Reminders(defaults=mapOf(Channel.TASK to policy)))}
            app.notifier.sync()
            awaitCondition {manager.activeNotifications.any{it.id==visible.id.hashCode()}}
            val shown=manager.activeNotifications.first{it.id==visible.id.hashCode()}.notification
            assertEquals(visible.title,shown.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString())
            store.update{it.copy(reminders=Reminders(defaults=mapOf(Channel.TASK to policy.copy(privateText=true))))}
            app.notifier.sync()
            awaitCondition {manager.activeNotifications.none{it.id==visible.id.hashCode()}}
            assertTrue(app.notifier.test(Data(),AlertRule(sound=Sound.QUIET)))
            awaitCondition{manager.activeNotifications.any{it.id==811}}
        }finally {store.update{old};manager.cancelAll();app.notifier.sync()}
    }
}

@RunWith(AndroidJUnit4::class)
class OfflineModelTest {
    @Test fun loadTestQuantizedModelAndRelease()=runBlocking {
        isolated()
        val model=catalog.first()
        val file=app.model("qa-small")
        assertTrue("须向隔离的调试包提供已校验测试模型",file.gguf() && file.length()==model.size)
        val old=app.store.load()
        val desc=ModelFile("qa-small",model.name,model.size,model.sha,"已就绪",model.size)
        try{
            app.store.update{Data(ai=Intelligence(active=desc.id,models=listOf(desc),power=0))}
            val result=Local.generate(app,RequestText("请用简体中文回答。","一加一等于几？只输出答案。",Operation.CHAT,18))
            assertTrue(result.output>0 && result.input>0)
            assertTrue(result.text.isNotBlank())
            instrumentation.sendStatus(0,Bundle().apply{putString("benchmark",result.report());putString("answer",result.text.take(60))})
            val source="通知：软件9901班明日晚上八点前必须提交离散数学作业。"
            val d=app.store.update{it.ingest(source,"测试班群")}
            val state=Analyzer.run(app,d.messages.first().id,false)
            val analyzed=app.store.load().messages.first()
            assertTrue(analyzed.info.summary in cleanText(source) || analyzed.info.summary in source)
            assertEquals(d.messages.first().info.deadline,analyzed.info.deadline)
            assertEquals(1,analyzed.attempts)
            instrumentation.sendStatus(0,Bundle().apply{putString("extraction",state);putString("analysisBench",app.store.state.value?.ai?.lastRun)})
        }finally {
            Local.release()
            app.store.update{old}
        }
    }
}
