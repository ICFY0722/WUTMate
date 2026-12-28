package cn.wutmate.ui

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.*
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import cn.wutmate.R
import cn.wutmate.domain.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.window.Dialog
import cn.wutmate.MainActivity

private val tabs = listOf(R.drawable.ic_house to "首页",R.drawable.ic_calendar_days to "课表",R.drawable.ic_inbox to "消息",
    R.drawable.ic_circle_check_big to "待办",R.drawable.ic_user_round to "我的")

@Composable fun Root(u:Hub) {
    val activity=androidx.activity.compose.LocalActivity.current as MainActivity
    val holder=rememberSaveableStateHolder()
    val retained=remember{mutableSetOf<String>()}
    val live=u.liveKeys
    SideEffect {
        for(id in retained-live)holder.removeState(id)
        retained.clear()
        retained.addAll(live)
    }
    BackHandler(enabled=(!u.root || u.tab!=0) && u.unlocked){u.back()}
    Box(Modifier.fillMaxSize().background(colors.background).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
        .imePadding(),contentAlignment=Alignment.TopCenter) {
        when {
            u.failed->Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center) {
                Blank(R.drawable.ic_database,"暂时无法读取本地数据","请检查手机剩余空间。原有数据会保留。","重试"){u.retry()}
            }
            !u.ready->Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center){Fish(100)}
            !u.unlocked->{
                // A stopped Activity may still recompose. Fragment transactions are safe once resumed.
                LaunchedEffect(activity,u.lockEntry) {
                    activity.lifecycle.currentStateFlow.first { it.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED) }
                    if(!u.unlocked) activity.authenticate(AuthGoal.UNLOCK)
                }
                Column(Modifier.align(Alignment.Center).padding(30.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=gap) {
                    Fish(108);Title("理小伴已锁定")
                    Action("验证身份",R.drawable.ic_fingerprint){activity.authenticate(AuthGoal.UNLOCK)}
                }
            }
            else->{
                Column(Modifier.widthIn(max=840.dp).fillMaxSize()) {
                    AnimatedContent(targetState=u.page,modifier=Modifier.weight(1f),transitionSpec={
                        (fadeIn(tween(160))+slideInVertically(tween(180)){it/55}) togetherWith fadeOut(tween(95))
                    },contentKey={it.uid},label="页面切换") { r->
                        holder.SaveableStateProvider(r.uid) { Content(u,r) }
                    }
                    if(u.root) Bottom(u) else Spacer(Modifier.navigationBarsPadding())
                }
                u.ask?.let { a->Confirm(a.title,a.text,a.action,{u.ask=null},a.accept) }
                if(u.busy.isNotBlank()) Dialog(onDismissRequest={}) {
                    Surface(shape=round,color=colors.surface) {
                        Row(Modifier.padding(24.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=gap) {
                            CircularProgressIndicator(Modifier.size(28.dp),strokeWidth=3.dp)
                            Body(u.busy,Modifier.weight(1f,fill=false))
                            LinkButton("取消"){u.currentJob?.cancel()}
                        }
                    }
                }
            }
        }
    }
}
@Composable fun GuardSecrets(u:Hub,active:Boolean) {
    val id=remember{newId()}
    DisposableEffect(active) {
        u.protect(id,active)
        onDispose {u.protect(id,false)}
    }
}
@Composable private fun Bottom(u:Hub) {
    Surface(shadowElevation=5.dp,color=colors.surface,modifier=Modifier.fillMaxWidth()) {
        Row(Modifier.navigationBarsPadding().padding(vertical=4.dp,horizontal=5.dp),verticalAlignment=Alignment.CenterVertically) {
            tabs.forEachIndexed { i,(icon,title)->
                val active=i==u.tab
                val color by animateColorAsState(if(active)colors.primary else muted,tween(150),label="标签颜色")
                Column(Modifier.weight(1f).heightIn(min=62.dp).clip(RoundedCornerShape(16.dp))
                    .clickable(role=Role.Tab){u.go(i)}.semantics { selected=active }.padding(vertical=5.dp),
                    verticalArrangement=Arrangement.spacedBy(4.dp,Alignment.CenterVertically),horizontalAlignment=Alignment.CenterHorizontally){
                    Box {
                        Glyph(icon,24,color)
                        if(i==2 && u.d.messages.any { !it.archived && !it.read && it.info.important }) Box(
                            Modifier.align(Alignment.TopEnd).offset(4.dp,0.dp).size(8.dp).background(colors.error,CircleShape).border(1.dp,colors.surface,CircleShape))
                    }
                    Text(title,fontSize=12.sp,lineHeight=17.sp,fontWeight=if(active)FontWeight.Bold else FontWeight.Medium,color=color,textAlign=TextAlign.Center)
                }
            }
        }
    }
}
@Composable fun MateButton(u:Hub) {
    Box(Modifier.size(48.dp).clip(CircleShape).clickable(role=Role.Button){u.open(Dest.CHAT)}.semantics { contentDescription="问理小伴" },contentAlignment=Alignment.Center){
        Fish(37)
    }
}
@Composable private fun Content(u:Hub,r:Route) {
    when(r.dest) {
        Dest.HOME -> Home(u)
        Dest.SCHEDULE -> Schedule(u)
        Dest.MESSAGES -> Inbox(u)
        Dest.TODOS -> TodoList(u)
        Dest.ME -> Me(u)
        Dest.CHAT -> Chat(u,r)
        Dest.PROFILE -> ProfileEditor(u)
        Dest.MEMORIES -> Memories(u)
        Dest.SETTINGS -> Appearance(u)
        Dest.PRIVACY -> Privacy(u)
        Dest.PERFORMANCE -> Performance(u)
        Dest.DIAGNOSTICS -> Diagnostics(u)
        Dest.ABOUT -> About(u)
        Dest.COURSE -> CourseEditor(u,r)
        Dest.COURSE_INFO -> CourseInfo(u,r)
        Dest.ADJUST -> Adjust(u,r)
        Dest.HISTORY -> Revisions(u)
        Dest.TERM -> TermSettings(u)
        Dest.HOLIDAY -> Holidays(u)
        Dest.FREE -> FreeTime(u,r)
        Dest.IMPORT_COURSES -> ImportCourses(u,r)
        Dest.EDIT_TODO -> TodoEditor(u,r)
        Dest.TODO_DETAIL -> TodoDetail(u,r)
        Dest.ADD_NOTICE -> AddNotice(u,r)
        Dest.NOTICE -> NoticeDetail(u,r)
        Dest.SOURCES -> Sources(u)
        Dest.DISCOVERY -> Discovery(u)
        Dest.FEEDS -> Feeds(u)
        Dest.REMINDERS -> RemindersScreen(u)
        Dest.ALERT -> AlertEditor(u,r)
        Dest.QUIET -> QuietSettings(u)
        Dest.STATUS -> Status(u)
        Dest.MODELS -> Models(u)
        Dest.API -> ApiScreen(u)
        Dest.BRIEF -> DailyBrief(u)
        Dest.SYNC_MAIL -> MailScreen(u)
        Dest.IWUT -> IwutScreen(u)
        Dest.ACADEMIC -> AcademicPage(u,r)
        Dest.SCHOOL_LOGIN -> SchoolLogin(u,r)
        Dest.SCHOOL_PASSWORD -> SchoolPassword(u,r)
    }
}
