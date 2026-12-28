package cn.wutmate.io

import kotlinx.coroutines.*
import okhttp3.Call
import okhttp3.Response
import java.io.IOException

/**
 * Run blocking IO away from Main and cancel the underlying socket as soon as the owner stops.
 * The caller does not release its file lock until the response and any output stream are closed.
 */
internal suspend fun <T> Call.readCancellable(read:suspend (Response)->T):T=withContext(Dispatchers.IO) {
    val call=this@readCancellable
    val watcher=launch(start=CoroutineStart.UNDISPATCHED) {
        try { awaitCancellation() }
        finally { if(!this@withContext.isActive) call.cancel() }
    }
    try {
        ensureActive()
        call.execute().use { response->
            ensureActive()
            read(response).also { ensureActive() }
        }
    } catch (e:IOException) {
        ensureActive()
        throw e
    } finally {
        watcher.cancel()
    }
}
