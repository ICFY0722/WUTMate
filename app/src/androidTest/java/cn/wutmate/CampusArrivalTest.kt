package cn.wutmate

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkManager
import cn.wutmate.ai.lanGranted
import cn.wutmate.domain.*
import cn.wutmate.sources.Jobs
import cn.wutmate.sources.AcademicSync
import cn.wutmate.sources.SchoolNetworkReceiver
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Only on the disposable WUT17 emulator. Exercise the actual default-network
 * callback, then pause within the quiet period, before any portal request. */
@RunWith(AndroidJUnit4::class)
class CampusArrivalTest {
    @Test fun wifiReturnQueuesThePortalAndPauseCancelsIt()=runBlocking<Unit> {
        assumeTrue(InstrumentationRegistry.getArguments().getString("wifiLab")=="WUT17")
        isolated()
        val cm=app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val wm=WorkManager.getInstance(app)
        val old=app.store.load()
        check(old.feeds.none{it.enabled} && !old.iwut.enabled && !old.capture.listener && !old.ai.autoAnalyze)
        check(cm.activeNetwork==null && app.lanGranted())
        fun pending()=wm.getWorkInfosForUniqueWork(Jobs.ARRIVAL).get().filter{!it.state.isFinished}
        val academic=app.academic
        val vault=cn.wutmate.data.Vault(app)
        val key=cn.wutmate.sources.AcademicSync.STORE_KEY
        check(!vault.contains(key))
        fun office(name:String)=wm.getWorkInfosForUniqueWork(name).get().filter{!it.state.isFinished}
        val arrival=cn.wutmate.sources.AcademicSync.CATCH_UP
        val retry=cn.wutmate.sources.AcademicSync.RETRY
        fun wifi(value:String) {
            ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand("svc wifi $value")).use{it.readBytes()}
        }
        suspend fun until(predicate:()->Boolean){
            val start=SystemClock.elapsedRealtime()
            while(!predicate()){
                check(SystemClock.elapsedRealtime()-start<25_000){"Lab network change timeout"}
                delay(250)
            }
        }
        try {
            val d=Data().subscribe(listOf(intranetPage),true)
            val f=intranetPage.at(d).copy(lastAttempt=now(),failure="等待校园网")
            app.store.update{d.feed(f)}
            val stamp=now()
            val prior=AcademicSnapshot(owner="fixture",auto=true,term="test",attempt=stamp,lastCalendarCheck=stamp,
                lessonTime=stamp,examTime=0,timetableRevision=4)
            vault.set(key,kotlinx.serialization.json.Json.encodeToString(AcademicSnapshot.serializer(),prior))
            academic.start()
            until{office(retry).size==1}
            assertTrue(SchoolNetworkReceiver.registered(app))
            until{office(AcademicSync.WATCH).size==1 && office(Jobs.PORTAL_WATCH).size==1}
            assertTrue(SchoolNetworkReceiver.registered(app,portal=true))
            delay(1500)
            assertTrue(office(arrival).isEmpty())
            assertTrue(pending().isEmpty())
            wifi("enable")
            until{cm.getNetworkCapabilities(cm.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)==true}
            until{pending().size==1 && office(arrival).size==1 && office(AcademicSync.ARRIVAL).size==1}
            assertTrue(office(AcademicSync.ARRIVAL).single().initialDelayMillis>MINUTE)
            assertEquals(stamp,academic.state.value.attempt)
            assertTrue(office(arrival).single().initialDelayMillis>MINUTE)
            academic.automatic(false)
            until{office(arrival).isEmpty() && office(retry).isEmpty() && office(AcademicSync.ARRIVAL).isEmpty()}
            assertFalse(SchoolNetworkReceiver.registered(app))
            until{office(AcademicSync.WATCH).isEmpty()}
            assertTrue(SchoolNetworkReceiver.registered(app,portal=true))
            assertEquals(f,intranetPage.at(app.store.load()))
            app.store.update{it.subscribe(listOf(intranetPage),false)}
            until{pending().isEmpty() && office(Jobs.PORTAL_WATCH).isEmpty()}
            assertFalse(SchoolNetworkReceiver.registered(app,portal=true))
            assertTrue(app.store.load().messages.isEmpty())
        } finally {
            try {academic.clear();app.store.update{old}} finally {wifi("disable")}
        }
    }
}

// The host drives the offline -> process killed -> Wi-Fi -> offline sequence.
// Keep the fixture in the cooldown so no school request runs on the lab Wi-Fi.
@RunWith(AndroidJUnit4::class)
class ColdArrivalTest {
    private fun offline(){
        assumeTrue(InstrumentationRegistry.getArguments().getString("wifiLab")=="WUT17")
        isolated()
        check(app.getSystemService(ConnectivityManager::class.java).activeNetwork==null)
    }
    private fun queued(name:String)=WorkManager.getInstance(app)
        .getWorkInfosForUniqueWork(name).get().filter{!it.state.isFinished}

    @Test fun arm()=runBlocking<Unit>{
        offline()
        val vault=cn.wutmate.data.Vault(app)
        check(!vault.contains(AcademicSync.STORE_KEY))
        val stamp=now()
        val prior=AcademicSnapshot(owner="cold-fixture",auto=true,term="test",attempt=stamp,
            lastCalendarCheck=stamp,lessonTime=stamp,examTime=stamp,timetableRevision=4)
        vault.set(AcademicSync.STORE_KEY,kotlinx.serialization.json.Json.encodeToString(AcademicSnapshot.serializer(),prior))
        app.academic.start()
        assertTrue(SchoolNetworkReceiver.registered(app))
        assertTrue(queued(AcademicSync.ARRIVAL).isEmpty())
        assertEquals(1,queued(AcademicSync.WATCH).size)
        assertTrue(queued(AcademicSync.RETRY).isEmpty())
        assertTrue(queued(AcademicSync.CATCH_UP).isEmpty())
    }

    @Test fun verifyAndClear()=runBlocking<Unit>{
        offline()
        app.academic.start()
        val s=app.academic.state.value
        check(s.owner=="cold-fixture")
        try{
            val work=queued(AcademicSync.ARRIVAL).single()
            assertTrue(AcademicSync.ARRIVAL in work.tags)
            assertTrue(work.initialDelayMillis>MINUTE)
            assertEquals(0,work.runAttemptCount)
            assertEquals(s.lessonTime,s.attempt)
        }finally{
            app.academic.clear()
        }
        assertFalse(SchoolNetworkReceiver.registered(app))
        assertTrue(queued(AcademicSync.ARRIVAL).isEmpty())
    }
}

// Two separate instrumentation invocations with a real host-driven reboot between them.
// The fixture contains no cookies or credentials. The host disconnects within the cooldown.
@RunWith(AndroidJUnit4::class)
class RebootArrivalTest {
    private val backup="lab-boot-portal"
    private val previous="lab-boot-work"
    private fun guard(){
        assumeTrue(InstrumentationRegistry.getArguments().getString("bootLab")=="WUT17")
        isolated()
        check(app.getSystemService(ConnectivityManager::class.java).activeNetwork==null)
    }
    private fun jobs(name:String)=WorkManager.getInstance(app).getWorkInfosForUniqueWork(name).get()
    private fun live(name:String)=jobs(name).filter{!it.state.isFinished}

    @Test fun armOffline()=runBlocking<Unit>{
        guard()
        val data=app.store.load()
        check(data.feeds.none{it.enabled} && !data.iwut.enabled && !data.capture.listener && !data.ai.autoAnalyze)
        val vault=cn.wutmate.data.Vault(app)
        check(!vault.contains(AcademicSync.STORE_KEY) && !vault.contains(backup) && app.lanGranted())
        val json=kotlinx.serialization.json.Json
        val portal=intranetPage
        val original=data.feeds.find{it.id==portal.feed().id}
        vault.set(backup,original?.let{json.encodeToString(Feed.serializer(),it)}?:"absent")
        vault.set(previous,"ids:"+jobs(Jobs.RESTORE).joinToString(","){it.id.toString()})
        val stamp=now()
        val s=AcademicSnapshot(owner="boot-fixture",term="test",auto=true,timetableRevision=4,
            lastCalendarCheck=stamp,attempt=stamp,lessonTime=stamp,examTime=stamp,gradeTime=stamp)
        vault.set(AcademicSync.STORE_KEY,json.encodeToString(AcademicSnapshot.serializer(),s))
        app.store.update{
            val subscribed=it.subscribe(listOf(portal),true)
            subscribed.feed(portal.at(subscribed).copy(lastAttempt=stamp,lastOk=stamp))
        }
        Jobs.restore(app)
        assertTrue(live(AcademicSync.ARRIVAL).isEmpty())
        assertTrue(live(Jobs.ARRIVAL).isEmpty())
        assertEquals(1,live(AcademicSync.WATCH).size)
        assertEquals(1,live(Jobs.PORTAL_WATCH).size)
    }

    @Test fun verifyAndClear()=runBlocking<Unit>{
        guard()
        val vault=cn.wutmate.data.Vault(app)
        val original=vault.read(backup)
        val prior=vault.read(previous)
        check(original.isNotBlank() && prior.startsWith("ids:"))
        app.academic.start()
        val s=app.academic.state.value
        check(s.owner=="boot-fixture")
        try{
            assertTrue(jobs(Jobs.RESTORE).any{
                it.id.toString() !in prior && it.state==androidx.work.WorkInfo.State.SUCCEEDED &&
                    it.outputData.getBoolean("boot",false)
            })
            val feed=intranetPage.at(app.store.load())
            assertTrue(feed.enabled && feed.failure.isEmpty())
            assertEquals(s.attempt,feed.lastAttempt)
            assertEquals(s.gradeTime,s.attempt)
            for(name in listOf(AcademicSync.ARRIVAL,Jobs.ARRIVAL)){
                val work=live(name).single()
                assertEquals(0,work.runAttemptCount)
                assertTrue(work.initialDelayMillis>8000L)
            }
        }finally{
            app.academic.clear()
            app.store.update{d->
                if(original=="absent")d.copy(feeds=d.feeds.filterNot{it.id==intranetPage.feed().id})
                else d.feed(kotlinx.serialization.json.Json.decodeFromString(Feed.serializer(),original))
            }
            vault.erase(backup)
            vault.erase(previous)
        }
        Jobs.restore(app)
        for(name in listOf(AcademicSync.ARRIVAL,Jobs.ARRIVAL,AcademicSync.WATCH,Jobs.PORTAL_WATCH))
            assertTrue(live(name).isEmpty())
        assertFalse(SchoolNetworkReceiver.registered(app))
        assertFalse(SchoolNetworkReceiver.registered(app,portal=true))
    }
}
