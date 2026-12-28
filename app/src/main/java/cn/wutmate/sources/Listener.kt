package cn.wutmate.sources

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationManagerCompat
import cn.wutmate.domain.*
import cn.wutmate.mate
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

fun Context.hasListener()=NotificationManagerCompat.getEnabledListenerPackages(this).contains(packageName)
class Listener:NotificationListenerService() {
    private val serial=Mutex()
    override fun onListenerConnected() { super.onListenerConnected();connected=true }
    override fun onListenerDisconnected() {
        connected=false
        if(mate.store.state.value?.capture?.listener==true)runCatching{requestRebind(ComponentName(this,Listener::class.java))}
    }
    override fun onDestroy() { connected=false;super.onDestroy() }

    override fun onNotificationPosted(sbn:StatusBarNotification?) {
        if(sbn==null || sbn.packageName==packageName || sbn.isOngoing || !connected)return
        val n=sbn.notification
        if((n.flags and Notification.FLAG_GROUP_SUMMARY)!=0 || n.visibility==Notification.VISIBILITY_SECRET)return
        val pkg=sbn.packageName
        val t=now()
        // Reject every notification without explicit Android group metadata. Only a clearly
        // identified study-platform event (never a message) may use the second branch.
        val extras=runCatching { n.extras }.getOrNull()?:return
        val group=runCatching { extras.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION,false) }.getOrDefault(false)
        val lesson=pkg=="com.chaoxing.mobile" && n.category in setOf(Notification.CATEGORY_EVENT,Notification.CATEGORY_REMINDER) &&
            runCatching { !extras.containsKey(Notification.EXTRA_MESSAGES) }.getOrDefault(false)
        val iwut=pkg==IWUT_PACKAGE && !group && n.category!=Notification.CATEGORY_MESSAGE &&
            runCatching{!extras.containsKey(Notification.EXTRA_MESSAGES)}.getOrDefault(false)
        if(pkg==IWUT_PACKAGE && !iwut || !group && !lesson && !iwut)return
        val title=if(group)runCatching {extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString()?.trim()?.take(120)}.getOrNull().orEmpty() else ""
        if(group&&title.isBlank())return
        mate.scope.launch {
            serial.withLock {
                runCatching {
                    val state=mate.store.load()
                    if(!state.capture.listener)return@runCatching
                    val label=chatPackages[pkg]?:runCatching {packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg,0)).toString()}.getOrDefault(pkg)
                    var src=Sender(pkg,label,group,title,channelPost=lesson||iwut)
                    val mode=state.access(src,t)
                    if(mode==Access.DROP)return@runCatching
                    var body:String?=null
                    if(iwut){
                        if(mode!=Access.READ)return@runCatching
                        val subject=extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
                        if(!iwutAcademicEvent(n.channelId.orEmpty(),subject))return@runCatching
                        body=iwutSummary(n.channelId.orEmpty(),subject){
                            (extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?:extras.getCharSequence(Notification.EXTRA_TEXT))?.toString().orEmpty()
                        }
                    }else if(mode==Access.READ) {
                        if(group){
                            val msg=androidx.core.app.NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(n)?.messages?.lastOrNull()
                            if(msg!=null){
                                val author=msg.person?.name?.toString()?.take(60).orEmpty()
                                src=src.copy(author=author.takeIf{it in state.capture.contacts}.orEmpty())
                                body=msg.text?.toString()
                            }
                        }
                        if(body==null)body=(extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?:extras.getCharSequence(Notification.EXTRA_TEXT))?.toString()
                        if(lesson&&!body.isNullOrBlank())body=listOfNotNull(extras.getCharSequence(Notification.EXTRA_TITLE)?.toString(),body).joinToString("\n")
                    }
                    mate.store.update { it.capture(src,body,sbn.postTime.coerceIn(1,t),t) }
                }.onFailure { runCatching { mate.store.update { it.issue("收到不支持的通知格式，未保存正文") } } }
            }
        }
    }
    companion object { @Volatile var connected=false;private set }
}
