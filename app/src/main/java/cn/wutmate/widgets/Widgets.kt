package cn.wutmate.widgets

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.res.Configuration
import androidx.core.graphics.toColorInt
import android.os.Build
import android.os.Bundle
import android.util.SizeF
import android.view.View
import android.widget.RemoteViews
import cn.wutmate.MateApp
import cn.wutmate.R
import cn.wutmate.domain.*
import cn.wutmate.mate
import cn.wutmate.notify.launchIntent
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class TodayWidget:MateWidget(TileKind.TODAY)
class NextWidget:MateWidget(TileKind.NEXT)
class TasksWidget:MateWidget(TileKind.TASKS)
class ExamWidget:MateWidget(TileKind.EXAM)
class BriefWidget:MateWidget(TileKind.BRIEF)

open class MateWidget(private val kind:TileKind):AppWidgetProvider() {
    override fun onUpdate(context:Context,manager:AppWidgetManager,ids:IntArray) = request(context,ids)
    override fun onAppWidgetOptionsChanged(context:Context,manager:AppWidgetManager,id:Int,options:Bundle) = request(context,intArrayOf(id))
    private fun request(ctx:Context,ids:IntArray){
        val token=goAsync()
        val app=ctx.mate
        app.scope.launch {
            try { Widgets.refresh(app,kind,ids) }
            finally {token?.finish()}
        }
    }
}

object Widgets {
    private val providers=mapOf(TileKind.TODAY to TodayWidget::class.java,TileKind.NEXT to NextWidget::class.java,
        TileKind.TASKS to TasksWidget::class.java,TileKind.EXAM to ExamWidget::class.java,TileKind.BRIEF to BriefWidget::class.java)
    private val lineIds=listOf(R.id.tile_0,R.id.tile_1,R.id.tile_2,R.id.tile_3)
    private val render=Mutex()
    private var pending:Job?=null
    @Synchronized fun request(app:MateApp,urgent:Boolean=false){
        pending?.cancel()
        pending=app.scope.launch {if(!urgent)delay(320);refresh(app)}
    }
    fun changed(app:MateApp,a:Data,b:Data) {
        if(a.options!=b.options || a.courses!==b.courses || a.messages!==b.messages || a.todos!==b.todos || a.term!=b.term)
            request(app,a.options!=b.options)
    }
    suspend fun refresh(app:MateApp,only:TileKind?=null,selected:IntArray?=null){
        try{
            render.withLock {
                val manager=AppWidgetManager.getInstance(app)?:return@withLock
                val d=app.store.load()
                val t=now()
                for((kind,provider) in providers){
                    if(only!=null&&only!=kind)continue
                    val ids=selected?:manager.getAppWidgetIds(ComponentName(app,provider))
                    for(id in ids) {
                        currentCoroutineContext().ensureActive()
                        val widget=if(Build.VERSION.SDK_INT>=31) RemoteViews(mapOf(
                            SizeF(125f,96f) to view(app,d,kind,0,id,t),
                            SizeF(199f,125f) to view(app,d,kind,1,id,t),
                            SizeF(245f,179f) to view(app,d,kind,2,id,t)
                        ))else{
                            val options=manager.getAppWidgetOptions(id)
                            val height=options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT)
                            val width=options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH)
                            view(app,d,kind,when{height>=180&&width>=245->2;height>=126&&width>=199->1;else->0},id,t)
                        }
                        manager.updateAppWidget(id,widget)
                    }
                }
            }
        }catch(e:CancellationException){throw e}
        catch(_:Exception){runCatching {app.store.update{it.issue("桌面组件刷新失败，请重新添加")}}}
    }

    fun view(ctx:Context,d:Data,kind:TileKind,size:Int,id:Int,at:Long):RemoteViews {
        val night=when(d.options.theme){
            1->false;2->true
            else->(ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK)==Configuration.UI_MODE_NIGHT_YES
        }
        val text=(if(night)"#E5EEF9"else "#122C4D").toColorInt()
        val muted=(if(night)"#B5CBE3"else "#425C79").toColorInt()
        val accent=(if(night)"#94C0FF"else "#165EC7").toColorInt()
        val tile=d.tile(kind,at,size)
        return RemoteViews(ctx.packageName,R.layout.mate_widget).apply{
            setInt(R.id.tile_root,"setBackgroundResource",if(night)R.drawable.tile_night else R.drawable.tile_day)
            setInt(R.id.tile_icon,"setColorFilter",accent)
            setTextViewText(R.id.tile_type,kind.label)
            setTextColor(R.id.tile_type,accent)
            setTextViewText(R.id.tile_title,tile.headline)
            setTextColor(R.id.tile_title,text)
            lineIds.forEachIndexed {i,view->
                setTextViewText(view,tile.lines.getOrNull(i).orEmpty())
                setTextColor(view,muted)
                setViewVisibility(view,if(i<tile.lines.size)View.VISIBLE else View.GONE)
            }
            setContentDescription(R.id.tile_root,(listOf(kind.label,tile.headline)+tile.lines).joinToString("，"))
            setOnClickPendingIntent(R.id.tile_root,launchIntent(ctx,61000+id,kind.tab,tile.link))
        }
    }
}
