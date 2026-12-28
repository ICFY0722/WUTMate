package cn.wutmate

import android.app.Application
import android.content.Context
import cn.wutmate.ai.ModelFiles
import cn.wutmate.data.Store
import cn.wutmate.sources.Jobs
import cn.wutmate.widgets.Widgets
import cn.wutmate.domain.*
import kotlinx.coroutines.*

val Context.mate get()=applicationContext as MateApp

class MateApp:Application() {
    val scope = CoroutineScope(SupervisorJob()+Dispatchers.IO)
    val academic by lazy { cn.wutmate.sources.AcademicSync(this) }
    val store by lazy { Store(this) }
    val notifier by lazy { cn.wutmate.notify.Notifier(this) }
    override fun onCreate() {
        super.onCreate()
        store.changed={ old,next ->
            runCatching {notifier.changed(old,next)}
            Jobs.changed(this,old,next)
            Widgets.changed(this,old,next)
        }
        scope.launch {
            runCatching { val d=store.update { it.prune() }; Jobs.start(this@MateApp,d) }
            runCatching { academic.start() }
            runCatching { notifier.sync() }
            Widgets.request(this@MateApp)
            runCatching { ModelFiles.reconcile(this@MateApp) }
        }
    }
}
