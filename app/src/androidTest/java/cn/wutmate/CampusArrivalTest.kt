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
            delay(1500)
            assertTrue(pending().isEmpty())
            wifi("enable")
            until{cm.getNetworkCapabilities(cm.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)==true}
            until{pending().size==1}
            assertEquals(f,intranetPage.at(app.store.load()))
            app.store.update{it.subscribe(listOf(intranetPage),false)}
            until{pending().isEmpty()}
            assertTrue(app.store.load().messages.isEmpty())
        } finally {
            try {app.store.update{old}} finally {wifi("disable")}
        }
    }
}
