package cn.wutmate.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import cn.wutmate.MateApp
import cn.wutmate.domain.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.filterNotNull

enum class AuthGoal { UNLOCK, ENABLE, DISABLE }

enum class Dest {
    HOME, SCHEDULE, MESSAGES, TODOS, ME, CHAT, PROFILE, MEMORIES, SETTINGS, PRIVACY, PERFORMANCE, DIAGNOSTICS, ABOUT,
    COURSE, COURSE_INFO, ADJUST, HISTORY, TERM, HOLIDAY, FREE, IMPORT_COURSES, EDIT_TODO, TODO_DETAIL, ADD_NOTICE, NOTICE,
    SOURCES, DISCOVERY, FEEDS, REMINDERS, ALERT, QUIET, STATUS, MODELS, API, BRIEF, SYNC_MAIL, IWUT, ACADEMIC, SCHOOL_LOGIN, SCHOOL_PASSWORD
}
data class Route(
    val dest:Dest, val id:String="", val day:Long=today(), val text:String="", val course:Course?=null,
    val todo:Todo?=null, val file:Uri?=null, val index:Int=0, val uid:String=newId()
) {
    // Lives only as long as this page, including configuration changes and nested term settings.
    internal val importDraft=if(dest==Dest.IMPORT_COURSES) CourseImportDraft() else null
}
data class Ask(val title:String,val text:String,val action:String,val accept:()->Unit)

class Hub(application:Application):AndroidViewModel(application) {
    val app = application as MateApp
    val repo = app.store
    var data by mutableStateOf(Data())
        private set
    var ready by mutableStateOf(false)
    var failed by mutableStateOf(false)
    var unlocked by mutableStateOf(false)
    // Retain the requested operation across rotation without retaining an Activity or callback.
    var pendingAuth:AuthGoal?=null
    var lockEntry by mutableIntStateOf(0)
    var tick by mutableLongStateOf(now())
    var tab by mutableIntStateOf(0)
    private val history = mutableStateListOf<Route>()
    val pages=listOf(Dest.HOME,Dest.SCHEDULE,Dest.MESSAGES,Dest.TODOS,Dest.ME).map { Route(it) }
    val page get()=history.lastOrNull()?:pages[tab]
    val root get()=history.isEmpty()
    val liveKeys get()=(pages+history).map{it.uid}.toSet()
    private val protectedInputs=mutableStateMapOf<String,Boolean>()
    val containsSecret get()=protectedInputs.isNotEmpty()
    fun protect(id:String,enabled:Boolean) { if(enabled)protectedInputs[id]=true else protectedInputs.remove(id) }
    var selectedDay by mutableLongStateOf(today())
    var todoDay by mutableLongStateOf(today())
    var scheduleView by mutableIntStateOf(0)
    var todoView by mutableIntStateOf(0)
    var ask by mutableStateOf<Ask?>(null)
    var busy by mutableStateOf("")
    var currentJob:Job?=null
    var resultNote by mutableStateOf("")
    var pendingAlert by mutableStateOf<AlertRule?>(null)
    var arrival by mutableStateOf<Intent?>(null)
    val d get()=data
    val day get()=today(tick)
    init {
        viewModelScope.launch {
            repo.state.filterNotNull().collect {
                if(!ready) unlocked=!it.options.lock
                data=it
                ready=true
            }
        }
        viewModelScope.launch { repo.failure.collect { failed=it } }
        retry()
    }
    fun retry() {
        failed=false
        viewModelScope.launch { runCatching { repo.load() }.onFailure { failed=true } }
    }
    fun go(i:Int) { history.clear();tab=i.coerceIn(0,4) }
    fun push(r:Route) { history.add(r) }
    fun open(dest:Dest, id:String="", day:Long=this.day, text:String="") = push(Route(dest,id,day,text))
    fun back() { if(history.isNotEmpty()) history.removeAt(history.lastIndex) else if(tab!=0) tab=0 }
    fun atDate(date:Long,mode:Int=1) { selectedDay=date; scheduleView=mode;go(1) }
    fun viewTodo(id:String) = open(Dest.TODO_DETAIL,id)
    fun newTodo(task:Todo=Todo())=push(Route(Dest.EDIT_TODO,todo=task))
    fun message(id:String) = open(Dest.NOTICE,id)
    fun confirm(title:String,explain:String,verb:String="确认",accept:()->Unit) { ask=Ask(title,explain,verb,accept) }
    fun toast(msg:String) { Toast.makeText(app,msg,Toast.LENGTH_SHORT).show() }
    fun work(label:String="",job:suspend ()->Unit) {
        if(label.isNotEmpty() && busy.isNotEmpty()) { toast("还有一项操作正在进行");return }
        val task=viewModelScope.launch {
            if(label.isNotBlank()) busy=label
            try { job() }
            catch(e:CancellationException){ throw e }
            catch(e:Exception) {
                val safe=e.message?.takeIf{ e is IllegalArgumentException && it.matches(Regex("[^a-zA-Z/:]{1,90}")) }
                toast(safe ?: "操作失败，请检查文件、网络或输入内容")
            } finally { if(label.isNotEmpty()) busy="" }
        }
        if(label.isNotEmpty())currentJob=task
    }
    fun change(msg:String="",after:()->Unit={}, op:(Data)->Data) {
        work {
            repo.update(op)
            if(msg.isNotBlank())toast(msg)
            after()
        }
    }
    fun save(msg:String="已保存",op:(Data)->Data) {
        val route=page.uid
        change(msg,{if(page.uid==route)back()},op)
    }
    fun toggle(t:Todo) {
        val completed=t.done
        change(if(completed)"已撤销完成" else if(t.repeat!=Repeat.NONE)"已完成，本次记录已保存" else "已完成") { s->
            val item=s.todos.firstOrNull { it.id==t.id }?:return@change s
            if(item.done!=completed || item.completions.size!=t.completions.size)s else s.todo(item.toggle())
        }
    }
    fun link(key:String) {
        val id=key.substringAfter(':')
        when(key.substringBefore(':')){
            "n"->message(id)
            "t"->viewTodo(id)
            "c"->open(Dest.COURSE_INFO,id)
            "d"->atDate(id.toLongOrNull()?:day)
            "p"->open(Dest.PROFILE)
        }
    }
}
