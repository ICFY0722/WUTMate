package cn.wutmate

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.ListenableWorker
import cn.wutmate.ai.*
import cn.wutmate.domain.*
import kotlinx.coroutines.*
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.net.InetAddress
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class ModelSystemTest {
    // Stops before inference. This fixture exercises the verified-file publication path only.
    @Test fun resumeAfterRenameAndProtectReadyFile()=runBlocking {
        isolated()
        val store=app.store
        val before=store.load()
        val id=newId()
        val file=app.model(id)
        val part=app.model(id,true)
        val bytes=ByteArray(1_048_576).apply {
            "GGUF".toByteArray().copyInto(this)
            this[4]=3
        }
        val token=newId()
        try{
            part.writeBytes(bytes)
            val m=CatalogModel(id,"隔离校验","test","fixture.gguf",part.length(),part.digestHex())
            val waiting=ModelFile(id,m.name,m.size,m.sha,"下载中",m.size,token)
            store.update{Data(ai=Intelligence(models=listOf(waiting)))}
            ModelFiles.runDownload(app,m,newId(),0)
            assertTrue(part.exists())
            assertFalse(file.exists())
            assertEquals(waiting,store.load().ai.models.single())
            ModelFiles.runDownload(app,m,token,0)
            assertFalse(part.exists())
            assertTrue(file.validFor(m))
            assertEquals(id,store.load().ai.active)
            ModelFiles.pause(app,waiting)
            ModelFiles.remove(app,id,onlyIncomplete=true)
            assertTrue(file.exists())
            assertEquals(READY,store.load().ai.models.single().status)
            store.update{Data(ai=Intelligence(models=listOf(waiting)))}
            ModelFiles.runDownload(app,m,token,0)
            assertEquals(READY,store.load().ai.models.single().status)
            ModelFiles.remove(app,id)
            assertFalse(file.exists())
            assertEquals("",store.load().ai.active)
            assertTrue(store.load().ai.models.isEmpty())
            part.writeBytes(bytes.apply{this[99]=1})
            store.update{Data(ai=Intelligence(models=listOf(waiting)))}
            val outcome=ModelFiles.runDownload(app,m,token,0)
            assertEquals(ListenableWorker.Result.failure(),outcome)
            assertFalse(file.exists()||part.exists())
            assertEquals(CORRUPT,store.load().ai.models.single().status)
        }finally{
            store.update{before}
            file.delete();part.delete()
        }
        Unit
    }

    @Test fun pausedJobAndInterruptedEnqueueCannotResumeAlone()=runBlocking {
        isolated()
        val store=app.store
        val before=store.load()
        val id=newId()
        val part=app.model(id,true)
        val token=newId()
        val m=CatalogModel(id,"隔离暂停","test","fixture.gguf",1_048_576,"")
        val waiting=ModelFile(id,m.name,m.size,m.sha,"等待下载",0L,token)
        try{
            part.writeBytes(ByteArray(12345))
            store.update{Data(ai=Intelligence(models=listOf(waiting)))}
            ModelFiles.pause(app,waiting)
            assertEquals(PAUSED,store.load().ai.models.single().status)
            assertEquals(12345L,store.load().ai.models.single().bytes)
            ModelFiles.runDownload(app,m,token,0)
            assertEquals(12345L,part.length())
            val second=waiting.copy(request=newId())
            store.update{Data(ai=Intelligence(models=listOf(second)))}
            ModelFiles.pause(app,waiting)
            assertEquals(second,store.load().ai.models.single())
            ModelFiles.reconcile(app)
            assertEquals(PAUSED,store.load().ai.models.single().status)
            assertTrue(app.modelSpace()>0)
            ModelFiles.remove(app,id,onlyIncomplete=true)
            assertFalse(part.exists())
            assertTrue(store.load().ai.models.isEmpty())
        }finally{
            store.update{before}
            part.delete()
        }
        Unit
    }

    @Test fun revokingApiAccessStopsPendingCallAndRetries()=runBlocking {
        isolated()
        val before=app.store.load()
        val server=MockWebServer()
        try {
            server.start(InetAddress.getByName("127.0.0.1"),0)
            val settings=Api(provider=OLLAMA,url="http://127.0.0.1:${server.port}",model="test-main",fallback="test-alt",timeout=60,retry=2)
            app.store.update{Data(ai=Intelligence(mode=Mode.REMOTE,api=settings,granted=setOf(Operation.CHAT)))}
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            val pending=async(Dispatchers.IO){
                runCatching{ApiEngine.generate(app,RequestText("本机测试","取消连接",Operation.CHAT))}
            }
            assertNotNull(server.takeRequest(6,TimeUnit.SECONDS))
            app.store.update{it.copy(ai=it.ai.copy(mode=Mode.LOCAL,granted=emptySet()))}
            val result=withTimeout(6_000){pending.await()}
            assertTrue(result.isFailure)
            assertEquals(1,server.requestCount)
            assertTrue(app.store.load().ai.lastRun.isEmpty())
        } finally {
            server.shutdown()
            app.store.update{before}
        }
        Unit
    }
}
