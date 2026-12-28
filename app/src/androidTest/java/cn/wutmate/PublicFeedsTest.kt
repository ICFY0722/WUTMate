package cn.wutmate

import android.os.Bundle
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.test.platform.app.InstrumentationRegistry
import cn.wutmate.domain.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Explicit opt-in only on a disposable WUT17 lab. Normal suites remain fully offline. */
@RunWith(AndroidJUnit4::class)
class PublicFeedsTest {
    @Test fun workManagerDeliversAuthorizedPublicNews()=runBlocking<Unit> {
        assumeTrue(InstrumentationRegistry.getArguments().getString("publicFeeds")=="WUT17")
        isolated()
        val keep=app.store.load()
        check(keep.feeds.none{it.enabled} && !keep.iwut.enabled && !keep.capture.listener && !keep.ai.autoAnalyze)
        val pages=campusPages.filterNot{it.localOnly}
        fun report(text:String){
            instrumentation.sendStatus(2,Bundle().apply{putString("publicCheck",text)})
        }
        try {
            app.store.update{Data().subscribe(pages,true)}
            // No call to the reader, manual refresh or external browser. Observe the scheduled worker.
            val began=SystemClock.elapsedRealtime()
            val manager=WorkManager.getInstance(app)
            var workerStarted=false
            var last=0
            while(SystemClock.elapsedRealtime()-began < 300_000) {
                val current=app.store.load().webFeeds()
                if(!workerStarted)workerStarted=manager.getWorkInfosForUniqueWork("campus-reconnect-v1").get()
                    .any{it.state==WorkInfo.State.RUNNING || it.state==WorkInfo.State.SUCCEEDED}
                val n=current.count{it.lastAttempt>0}
                if(n!=last){
                    report("$n/${pages.size} checked")
                    last=n
                }
                if(n==pages.size)break
                delay(1500)
            }
            val d=app.store.load()
            val results=d.webFeeds()
            val all=d.messages.flatMap{it.origins}
            for(f in results.filter{it.lastOk<=0})report("${f.id} ${f.failure.ifBlank{"未完成"}}")
            report("ok=${results.count{it.lastOk>0}} total=${results.size} messages=${d.messages.size} archived=${d.messages.count{it.archived}} origins=${all.size} quotes=${all.count{it.quotedWeb()}} intranetLinks=${all.count{campusPortalArticle(it.link)}}")
            report("workerStarted=$workerStarted")
            assertTrue(workerStarted)
            assertEquals(pages.size,results.size)
            assertTrue(results.all{it.lastAttempt>0})
            assertTrue(results.any{it.lastOk>0})
            assertTrue(all.isNotEmpty() && all.all{it.dateOnly && it.excerpt && it.link.isNotEmpty()})
            assertTrue(d.messages.none{it.analysisPending})
            assertTrue(d.courses.isEmpty() && d.todos.isEmpty())
            assertFalse(intranetPage.at(d).enabled)
            d.snapshot(now()).validate()
        } finally {
            app.store.update{keep}
            assertEquals(keep,app.store.load())
        }
    }
}
