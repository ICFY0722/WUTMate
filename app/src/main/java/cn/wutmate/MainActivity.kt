package cn.wutmate

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalView
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.core.view.WindowCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import cn.wutmate.domain.now
import cn.wutmate.ui.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity:FragmentActivity() {
    private val u by viewModels<Hub>()
    private lateinit var prompt:BiometricPrompt
    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        prompt=BiometricPrompt(this,ContextCompat.getMainExecutor(this),object:BiometricPrompt.AuthenticationCallback(){
            override fun onAuthenticationSucceeded(result:BiometricPrompt.AuthenticationResult) {
                val goal=u.pendingAuth?:return
                u.pendingAuth=null
                if(!lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))return
                u.unlocked=true
                if(goal!=AuthGoal.UNLOCK) {
                    val enabled=goal==AuthGoal.ENABLE
                    u.change(if(enabled)"已开启应用锁" else "已关闭应用锁") {
                        it.copy(options=it.options.copy(lock=enabled))
                    }
                }
            }
            override fun onAuthenticationError(code:Int,msg:CharSequence){ u.pendingAuth=null }
        })
        if(savedInstanceState==null) receive(intent)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) { while(true) { u.tick=now();delay(15_000) } }
        }
        setContent {
            val night=when(u.d.options.theme) { 1->false;2->true;else->androidx.compose.foundation.isSystemInDarkTheme() }
            val view=LocalView.current
            SideEffect {
                WindowCompat.getInsetsController(window,view).apply {
                    isAppearanceLightStatusBars=!night
                    isAppearanceLightNavigationBars=!night
                }
                if(u.d.options.lock || u.containsSecret) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
            LaunchedEffect(u.ready,u.unlocked,u.arrival) {
                if(u.ready && u.unlocked) u.arrival?.let { i->u.arrival=null;routeIntent(i) }
            }
            MateStyle(night) { Root(u) }
        }
    }
    override fun onNewIntent(intent:Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        receive(intent)
    }
    private fun receive(i:Intent?) { if(i!=null && (i.action==Intent.ACTION_SEND || i.action=="cn.wutmate.OPEN")) u.arrival=i }
    private fun routeIntent(i:Intent) {
        if(i.action==Intent.ACTION_SEND) {
            val uri=runCatching { IntentCompat.getParcelableExtra(i,Intent.EXTRA_STREAM,Uri::class.java) }.getOrNull()?.takeIf { it.scheme=="content" }
            val text=runCatching { i.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()?.take(30000) }.getOrNull().orEmpty()
            val course=i.type?.contains("sheet")==true || i.type?.contains("excel")==true
            u.push(Route(if(course)Dest.IMPORT_COURSES else Dest.ADD_NOTICE,text=text,file=uri))
        } else {
            val id=i.getStringExtra("ref").orEmpty().take(64)
            u.go(i.getIntExtra("tab",0))
            if(id=="@school"){
                u.open(Dest.ACADEMIC)
                if(u.app.academic.school.hasChallenge())u.open(Dest.SCHOOL_LOGIN,id="verify")
            }
            else if(id==cn.wutmate.notify.Notifier.GRADES_REF)u.open(Dest.ACADEMIC,id="grades")
            else if(id==cn.wutmate.notify.Notifier.OFFICE_REF)u.open(Dest.ACADEMIC,id="changes")
            else if(id=="@brief")u.open(Dest.BRIEF)
            else if(id=="@today")u.atDate(u.day)
            else if(id=="@tasks")u.todoView=0
            else if(id.isNotBlank()) {
                when {
                    u.d.todos.any { it.id==id } -> u.viewTodo(id)
                    u.d.courses.any { it.id==id } -> u.open(Dest.COURSE_INFO,id)
                    u.d.messages.any { it.id==id } -> u.message(id)
                }
            }
        }
    }
    fun authenticate(goal:AuthGoal) {
        if(u.pendingAuth!=null || supportFragmentManager.isStateSaved ||
            !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))return
        val methods=BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL
        if(BiometricManager.from(this).canAuthenticate(methods)!=BiometricManager.BIOMETRIC_SUCCESS) {
            u.toast("请在系统设置中先设置锁屏密码或生物识别");return
        }
        u.pendingAuth=goal
        prompt.authenticate(BiometricPrompt.PromptInfo.Builder().setTitle("解锁理小伴")
            .setSubtitle("验证身份以访问你的校园数据").setAllowedAuthenticators(methods).build())
    }
    override fun onResume() {
        super.onResume()
        u.app.notifier.request()
        u.app.academic.catchUp()
        cn.wutmate.sources.Jobs.enqueueDue(u.app,false)
        cn.wutmate.sources.IwutBridge.refreshIfDue(u.app)
        u.tick=now()
    }
    override fun onStop() {
        if(u.d.options.lock && !isChangingConfigurations) {
            u.unlocked=false
            u.lockEntry++
        }
        super.onStop()
    }
}
