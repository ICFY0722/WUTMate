package cn.wutmate.ui

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Checkbox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import cn.wutmate.R
import cn.wutmate.domain.*
import cn.wutmate.notify.appSettings
import cn.wutmate.sources.IwutBridge
import cn.wutmate.sources.canReadSchedule

@Composable internal fun IwutMenu(u:Hub) {
    val state=u.d.iwut
    val changes=remember(state,u.d.courses,u.d.term){u.d.iwutChanges().size}
    MenuItem(R.drawable.ic_calendar_clock,"掌上吾理课表",
        if(changes>0)"$changes 个课次待核对" else state.status(),colors.secondary){u.open(Dest.IWUT)}
}

@Composable private fun IwutRow(c:Course,checked:Boolean,warn:String,onChange:(Boolean)->Unit) {
    Sheet(onTap={onChange(!checked)}) {
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically){
            Checkbox(checked,onCheckedChange=onChange)
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(5.dp)){
                Lead(c.name)
                Body("${date(c.onDay)}  ${weekName(c.onDay)}  ${c.span}",color=colors.primary)
                val where=listOf(c.teacher,c.place).filter(String::isNotEmpty).joinToString(" · ")
                if(where.isNotBlank())Note(where)
                if(warn.isNotBlank())Note(warn,color=colors.error)
            }
        }
    }
}

@Composable fun IwutScreen(u:Hub) {
    val d=u.d
    val state=d.iwut
    val diff=remember(state,d.courses,d.term){d.iwutChanges()}
    var add by remember(diff){mutableStateOf(diff.best)}
    var remove by remember(diff){mutableStateOf(emptySet<String>())}
    var denied by remember{mutableStateOf(false)}
    fun enable(){
        denied=false
        u.change("已开启，只读同步"){it.copy(iwut=IwutState(grant=newId()))}
    }
    val request=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){ok->
        if(ok)enable() else denied=true
    }
    fun apply(){
        val old=remove
        val new=add
        val clashes=new.count{it in diff.collisions}
        val prompt=buildString {
            append("加入 ${new.size} 次课，移除 ${old.size} 次课。")
            if(clashes>0)append("其中 $clashes 次有时间冲突。")
            if(old.isNotEmpty())append("请确认不再需要这些课次，相关提醒会一起取消。")
            append("只修改理小伴，可在课表的「修改记录」撤销。")
        }
        u.confirm("更新本机课表",prompt,"确认更新"){
            u.change("课表已更新"){
                require(u.app.canReadSchedule()){"日历授权已关闭，请重新核对"}
                it.acceptIwut(d,new,old)
            }
        }
    }
    PageList("掌上吾理课表",u::back,actions={
        if(state.enabled)IconTap(R.drawable.ic_refresh_cw,"检查专用日历"){
            u.work("正在读取专用日历"){u.toast(IwutBridge.refresh(u.app,true))}
        }
    }) {
        item{
            FormBlock("自动读取课表"){
                Body("先在掌上吾理选择「同步到日历」，勾选「本地日历」并同步。理小伴会定期检查今天起 183 天内的课次，无需登录教务网站。")
                if(state.enabled){
                    Toggle("定期检查专用日历",true,"约每小时一次。断网时也可以读取已同步的课次。"){v->
                        if(!v)u.confirm("关闭自动读取","清除未应用的预览，保留已确认的课程和修改记录。","关闭"){
                            u.change("已关闭读取"){it.copy(iwut=IwutState())}
                        }
                    }
                    if(state.lastOk>0)Note("上次成功  ${timestamp(state.lastOk)}")
                    if(state.lastAttempt==0L)Note("正在等待系统日历")
                    if(state.failure.isNotBlank())Note(state.failure,color=colors.tertiary)
                    if(state.fresh) {
                        Lead("已读 ${state.entries.size} 次 · 课表已有 ${diff.present} 次")
                        if(state.entries.isEmpty())Note("专用日历中没有近期课次。请核对掌上吾理的同步目标与学期。现有课表已保留。")
                        if(state.skipped>0)Note("跳过 ${state.skipped} 条无效或跨天日程，未据此推断停课。")
                        if(diff.size==0 && state.entries.isNotEmpty())Note("没有需要确认的变化。")
                    }
                }else{
                    if(state.failure.isNotBlank())Note(state.failure,color=colors.tertiary)
                    Note("只读专用日历，不读取个人日历，不回写。若掌上吾理尚未更新，理小伴也无法提前获得新课表。")
                    Action("授权并开启读取",R.drawable.ic_calendar_days,Modifier.fillMaxWidth()){
                        u.confirm("只读掌上吾理专用日历","Android 的日历授权覆盖整个日历服务。理小伴仅查询掌上吾理的专用本机日历，读取课程、教师、时间和教室。预览留在本机，确认后才修改课表。","继续"){
                            if(u.app.canReadSchedule())enable() else request.openSystem(u.app,Manifest.permission.READ_CALENDAR)
                        }
                    }
                    if(denied){
                        Note("尚未获得日历权限，可在应用设置中允许。",color=colors.tertiary)
                        LinkButton("打开应用设置"){u.app.appSettings()}
                    }
                }
            }
        }
        if(diff.size>0) {
            item{FormBlock("核对变化"){
                Body("${diff.add.size} 次待加入，${diff.missing.size} 次待核实是否移除。")
                Note("只预选不冲突的新课。日历里消失的课次也可能只是同步延迟，核实后再勾选移除。")
                Action("应用所选变化 · ${add.size+remove.size} 次",Modifier.fillMaxWidth(),
                    enabled=add.isNotEmpty()||remove.isNotEmpty(),click=::apply)
                Wrap{
                    LinkButton("只选无冲突新课"){add=diff.best;remove=emptySet()}
                    LinkButton("取消全选"){add=emptySet();remove=emptySet()}
                }
            }}
            if(diff.missing.isNotEmpty())item{Heading("日历中不再显示")}
            items(diff.missing,key={"old-"+it.id}){c->
                IwutRow(c,c.id in remove,"勾选后将从理小伴移除此课次"){v->remove=if(v)remove+c.id else remove-c.id}
            }
            if(diff.add.isNotEmpty())item{Heading("日历中的新课")}
            items(diff.add,key={it.id}){c->
                IwutRow(c,c.id in add,if(c.id in diff.collisions)"与其他课次时间重叠" else ""){v->
                    add=if(v)add+c.id else add-c.id
                }
            }
        }
        item{Sheet(pad=0){
            MenuItem(R.drawable.ic_bell,"接收考试和课表变动通知","在通知使用权和应用白名单中允许掌上吾理。考试提醒以消息形式收取。"){u.open(Dest.SOURCES)}
        }}
    }
}
