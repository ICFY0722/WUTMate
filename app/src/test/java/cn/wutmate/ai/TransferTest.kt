package cn.wutmate.ai

import cn.wutmate.domain.ModelFile
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.*
import org.junit.Assert.*
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.TimeUnit

class TransferTest {
    private val server=MockWebServer()
    private val client=OkHttpClient.Builder().readTimeout(30,TimeUnit.SECONDS).build()
    private lateinit var file:File
    private lateinit var url:String

    @Before fun prepare(){
        file=Files.createTempFile("wut-mate-", ".part").toFile()
        server.start()
        url=server.url("/test.gguf").toString()
    }
    @After fun close(){
        client.dispatcher.cancelAll()
        client.connectionPool.evictAll()
        server.shutdown()
        file.delete()
    }
    private suspend fun part()=transfer(client,url,10,file){true}

    @Test fun append206AndAcceptCompleteWithoutRequest()=runBlocking {
        file.writeText("0123")
        server.enqueue(MockResponse().setResponseCode(206).setHeader("Content-Range","bytes 4-9/10").setBody("456789"))
        assertTrue(part())
        val request=server.takeRequest(5,TimeUnit.SECONDS)!!
        assertEquals("bytes=4-",request.getHeader("Range"))
        assertEquals("identity",request.getHeader("Accept-Encoding"))
        assertEquals("0123456789",file.readText())
        assertTrue(part())
        assertEquals(1,server.requestCount)
    }

    @Test fun restartOnFullResponseWithoutDuplicatePrefix()=runBlocking {
        file.writeText("old")
        server.enqueue(MockResponse().setBody("abcdefghij"))
        assertTrue(part())
        assertEquals("bytes=3-",server.takeRequest().getHeader("Range"))
        assertEquals("abcdefghij",file.readText())
    }

    @Test fun refusalBeforeOpeningOrOverwritingPart()=runBlocking {
        file.writeText("abc")
        val cases=listOf(
            MockResponse().setResponseCode(206).setHeader("Content-Range","bytes 4-9/10").setBody("efghij"),
            MockResponse().setResponseCode(206).setHeader("Content-Range","bytes 3-9/11").setBody("defghij"),
            MockResponse().setResponseCode(206).setHeader("Content-Range","bytes 3-9/10").setBody("defgh"),
            MockResponse().setResponseCode(206).setBody("defghij"),
            MockResponse().setResponseCode(404).setBody("not found"),
            MockResponse().setBody("unrelated"),
            MockResponse().setResponseCode(206).setHeader("Content-Range","bytes 3-1/10").setBody("")
        )
        for(r in cases){
            server.enqueue(r)
            assertTrue(runCatching{part()}.exceptionOrNull() is IOException)
            assertEquals("abc",file.readText())
        }
    }

    @Test fun boundedChunksAndPauseBeforeRestart()=runBlocking {
        file.writeText("abc")
        server.enqueue(MockResponse().setBody("0123456789"))
        assertFalse(transfer(client,url,10,file){false})
        assertEquals("abc",file.readText())
        server.enqueue(MockResponse().setResponseCode(206).setHeader("Content-Range","bytes 3-5/10").setBody("def"))
        assertFalse(part())
        assertEquals("abcdef",file.readText())
        server.enqueue(MockResponse().setResponseCode(206).setHeader("Content-Range","bytes 6-9/10").setBody("ghij"))
        assertTrue(part())
        assertEquals("abcdefghij",file.readText())
    }

    @Test fun cancelInterruptedReadDoesNotKeepWriting()=runBlocking {
        file.writeText("abc")
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val reading=launch(Dispatchers.IO){part()}
        assertNotNull(server.takeRequest(4,TimeUnit.SECONDS))
        withTimeout(4_000){reading.cancelAndJoin()}
        assertEquals(0,client.dispatcher.runningCallsCount())
        assertEquals("abc",file.readText())
    }

    @Test fun storageReserveAndIntegrity()=runBlocking {
        val small="0123456789".toByteArray()
        assertTrue(runCatching{copyModel(small.inputStream(),file,MODEL_RESERVE+9){}}.exceptionOrNull() is NotEnoughSpace)
        assertEquals(0L,file.length())
        copyModel(small.inputStream(),file,MODEL_RESERVE+10){}
        assertEquals(10L,file.length())
        assertFalse(file.gguf())
        val data=ByteArray(1_048_576)
        "GGUF".toByteArray().copyInto(data)
        data[4]=3
        file.writeBytes(data)
        val f=CatalogModel("test","test","test","test",data.size.toLong(),file.digestHex())
        assertTrue(file.validFor(f))
        data[900]=1
        file.writeBytes(data)
        assertFalse(file.validFor(f))
    }

    @Test fun oldAndStoppedJobsCannotPublish() {
        val active=ModelFile("test","test",10,status="校验中",request="new")
        assertTrue(active.owns("new"))
        assertFalse(active.owns("old"))
        for(state in listOf(READY,PAUSED,CORRUPT,FAILED,STORAGE_LOW))assertFalse(active.copy(status=state).owns("new"))
    }
}
