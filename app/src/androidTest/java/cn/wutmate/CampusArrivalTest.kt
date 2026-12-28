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
            until{office(AcademicSync.WATCH).size==1}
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
            assertEquals(f,intranetPage.at(app.store.load()))
            app.store.update{it.subscribe(listOf(intranetPage),false)}
            until{pending().isEmpty()}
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
