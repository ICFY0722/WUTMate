package cn.wutmate.ai

import android.content.Context
import android.os.StatFs
import android.os.storage.StorageManager
import cn.wutmate.io.readCancellable
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

internal const val MODEL_RESERVE=200L*1024*1024
internal const val MODEL_MAX=6L*1024*1024*1024

/** No attempt to evict user caches. StorageManager can return a higher value than currently free. */
internal suspend fun Context.modelSpace():Long=withContext(Dispatchers.IO){
    val free=StatFs(filesDir.absolutePath).availableBytes
    val manager=getSystemService(StorageManager::class.java)
    val allocatable=runCatching { manager.getAllocatableBytes(manager.getUuidForPath(filesDir)) }.getOrDefault(free)
    minOf(allocatable,free).coerceAtLeast(0)
}
internal fun Context.checkFreeSpace() {
    if(StatFs(filesDir.absolutePath).availableBytes<=MODEL_RESERVE)throw NotEnoughSpace()
}
internal class NotEnoughSpace:IllegalArgumentException("存储空间不足，请先释放空间")
internal fun checkRequired(free:Long,bytes:Long) {
    if(bytes !in 0L..MODEL_MAX || free-MODEL_RESERVE<bytes)throw NotEnoughSpace()
}

internal suspend fun File.digestHex():String {
    val md=MessageDigest.getInstance("SHA-256")
    val buf=ByteArray(256*1024)
    inputStream().use { input->
        while(true) {
            currentCoroutineContext().ensureActive()
            val n=input.read(buf)
            if(n<0) break
            md.update(buf,0,n)
        }
    }
    return md.digest().joinToString(""){ (it.toInt() and 255).toString(16).padStart(2,'0') }
}

internal suspend fun File.validFor(m:CatalogModel)=length()==m.size && gguf() && digestHex()==m.sha

internal suspend fun copyModel(input:InputStream,temp:File,free:Long,checkStorage:()->Unit) {
    val buffer=ByteArray(256*1024)
    var written=0L
    var checkAt=0L
    temp.outputStream().use { output->
        while(true) {
            currentCoroutineContext().ensureActive()
            val n=input.read(buffer)
            if(n<0)break
            require(written+n<=MODEL_MAX){"模型文件超过 6 GB"}
            checkRequired(free,written+n)
            if(written>=checkAt){checkStorage();checkAt=written+32*1024*1024}
            output.write(buffer,0,n)
            written+=n
        }
    }
}

private val contentRange=Regex("""bytes (\d+)-(\d+)/(\d+)""",RegexOption.IGNORE_CASE)
private fun expect(condition:Boolean) { if(!condition)throw IOException("Invalid model response") }

/**
 * Returns true only when the expected number of bytes are present. A 200 response to a
 * Range request restarts from zero. A malformed 206 must never be appended to good data.
 * Publication is a separate step after verifying header, size and SHA-256.
 */
internal suspend fun transfer(
    client:OkHttpClient, url:String, size:Long, temp:File,
    progress:(written:Long)->Boolean
):Boolean {
    require(size in 1..MODEL_MAX)
    if(temp.length()>size)check(temp.delete())
    val offset=temp.length()
    if(offset==size)return true
    val request=Request.Builder().url(url).header("Accept-Encoding","identity").apply {
        if(offset>0) header("Range","bytes=$offset-")
    }.build()
    return client.newCall(request).readCancellable { response->
        val partial=response.code==206
        expect(partial || response.code==200)
        expect(response.header("Content-Encoding","identity").equals("identity",ignoreCase=true))
        val body=response.body?:throw IOException("Missing content")
        val start=if(partial)offset else 0L
        val end=if(partial) {
            val match=contentRange.matchEntire(response.header("Content-Range").orEmpty())
                ?:throw IOException("Invalid range")
            val (first,last,total)=match.destructured
            val lastByte=last.toLongOrNull()?:throw IOException("Invalid end")
            expect(first.toLongOrNull()==offset && total.toLongOrNull()==size && lastByte in offset until size)
            lastByte+1
        } else {
            expect(response.header("Content-Range")==null)
            size
        }
        expect(body.contentLength()==-1L || body.contentLength()==end-start)
        expect(temp.length()==offset)
        if(!progress(start))return@readCancellable false
        val bytes=ByteArray(256*1024)
        var written=start
        val data=body.byteStream()
        FileOutputStream(temp,partial).use { out->
            while(true){
                currentCoroutineContext().ensureActive()
                val n=data.read(bytes)
                if(n<0)break
                currentCoroutineContext().ensureActive()
                expect(written+n<=end)
                out.write(bytes,0,n)
                written+=n
                if(!progress(written))return@readCancellable written==size
            }
        }
        expect(written==end)
        written==size
    }
}
