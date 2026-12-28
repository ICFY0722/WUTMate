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


import android.app.ActivityManager
import android.content.Context
import cn.wutmate.notify.*
import cn.wutmate.BuildConfig
import android.service.notification.NotificationListenerService
import java.util.Locale

@Composable fun Me(u:Hub) {
    val d=u.d;val p=d.profile
    PageList("我的",actions={MateButton(u)}) {
        item {
            Sheet(pad=19,bg=colors.primaryContainer,onTap={u.open(Dest.PROFILE)}) {
                val stacked=largeText
                val group=listOf(p.grade,p.group).filter { it.isNotBlank() }
                Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=gap) {
                    Box(Modifier.clip(CircleShape).background(colors.surface).padding(5.dp)){Fish(if(stacked)44 else 64)}
                    Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)) {
                        Title(p.nickname,color=colors.onPrimaryContainer)
                        if(!stacked) {
                            Body(p.school)
                            Note(group.joinToString(" · "))
                        }
                    }
                    Glyph(R.drawable.ic_square_pen,20,colors.primary,"编辑资料")
                }
                if(stacked) {
                    Spacer(Modifier.height(10.dp))
                    Body(p.school)
                    Wrap { group.forEach { Note(it) } }
                }
            }
        }
        item {
            Sheet(pad=0) {
                MenuItem(R.drawable.ic_bell_ring,"消息与提醒",if(!u.app.canNotify())"通知未开启"else "分类提醒、铃声和免打扰"){u.open(Dest.REMINDERS)}
                Div()
                MenuItem(R.drawable.ic_radio,"消息来源","通知访问、网站、邮箱与七天观察",colors.secondary){u.open(Dest.SOURCES)}
                Div()
                MenuItem(R.drawable.ic_calendar_range,"学期与作息",d.term.weekLabel(u.day),colors.tertiary){u.open(Dest.TERM)}
                Div()
                AcademicMenu(u)
            }
        }
        item {
            Heading("理小伴助理")
            Sheet(pad=0) {
                MenuItem(R.drawable.ic_sparkles,"对话与计划"){u.open(Dest.CHAT)}
                Div()
                MenuItem(R.drawable.ic_cpu,"本地模型",if(d.ai.active.isBlank())"未加载模型，规则功能可用"else d.ai.models.find{it.id==d.ai.active}?.name.orEmpty()){u.open(Dest.MODELS)}
                Div()
                MenuItem(R.drawable.ic_server,"模型接口与预算",d.ai.mode.label,colors.secondary){u.open(Dest.API)}
                Div()
                MenuItem(R.drawable.ic_brain_circuit,"偏好与记忆","${d.memories.size} 条偏好",colors.tertiary){u.open(Dest.MEMORIES)}
            }
        }
        item {
            Heading("应用设置")
            Sheet(pad=0) {
                MenuItem(R.drawable.ic_palette,"外观",trailing=listOf("跟随系统","浅色","深色")[d.options.theme]){u.open(Dest.SETTINGS)}
                Div()
                MenuItem(R.drawable.ic_shield_check,"隐私与数据","应用锁、备份、恢复和保留时长",colors.secondary){u.open(Dest.PRIVACY)}
                Div()
                MenuItem(R.drawable.ic_battery_charging,"性能与省电",trailing=listOf("省电","均衡","高性能")[d.ai.power]){u.open(Dest.PERFORMANCE)}
                if(d.options.debug){Div(); MenuItem(R.drawable.ic_activity,"开发者诊断",color=colors.tertiary){u.open(Dest.DIAGNOSTICS)}}
                Div()
                MenuItem(R.drawable.ic_info,"关于理小伴",trailing=BuildConfig.VERSION_NAME){u.open(Dest.ABOUT)}
            }
        }
    }
}
@Composable fun ProfileEditor(u:Hub) {
    var p by saved(u.d.profile)
    var interests by rememberSaveable{mutableStateOf(p.interests.joinToString("、"))}
    fun save(){
        if(p.nickname.isBlank() || p.school.isBlank()) {u.toast("请填写昵称和学校");return}
        u.save("个人档案已保存"){it.copy(profile=p.copy(nickname=p.nickname.trim(),interests=interests.words()))}
    }
    Form("个人档案",u::back,{LinkButton("保存",onClick=::save)}) {
        FormBlock("校园身份"){
            Field("昵称",p.nickname,max=32){p=p.copy(nickname=it)}
            Field("学校",p.school){p=p.copy(school=it)}
            Field("年级",p.grade){p=p.copy(grade=it)}
            Field("专业",p.major){p=p.copy(major=it)}
            Field("班级",p.group){p=p.copy(group=it)}
            Field("校区",p.campus){p=p.copy(campus=it)}
        }
        FormBlock("我关心的事"){
            Field("兴趣方向",interests,lines=2,hint="用顿号或换行分隔"){interests=it}
            Field("教师、辅导员、班委",p.people,lines=2){p=p.copy(people=it)}
            Field("社团",p.clubs){p=p.copy(clubs=it)}
            Field("学习目标",p.goals,lines=2){p=p.copy(goals=it)}
            Field("作息习惯",p.routine,lines=2){p=p.copy(routine=it)}
            Field("其他关注事项",p.interestsExtra,lines=2){p=p.copy(interestsExtra=it)}
            Note("用于本机匹配消息与安排学习。不会自动向学校提交资料。")
        }
        Action("保存档案",R.drawable.ic_check,Modifier.fillMaxWidth(),click=::save)
    }
}
@Composable fun Memories(u:Hub) {
    var editing by remember { mutableStateOf<Memory?>(null) }
    val d=u.d
    PageList("偏好与记忆",u::back,actions={IconTap(R.drawable.ic_plus,"添加记忆",colors.primary){editing=Memory(word="")}}){
        item { Note("你可以在消息详情中标注并记住关键词。降低关注只影响排序和相关性判断，不会丢弃重要信息。") }
        editing?.let { m->item {
            FormBlock("记住关键词"){
                Field("关键词或短语",m.word,max=60){editing=m.copy(word=it)}
                Field("备注",m.note,max=160){editing=m.copy(note=it)}
                Choices(listOf("优先关注","降低关注"),if(m.prefer)0 else 1){editing=m.copy(prefer=it==0)}
                Wrap {
                    Action("保存",enabled=m.word.isNotBlank()){
                        u.change("已更新记忆"){s->s.copy(memories=listOf(m.copy(word=m.word.trim()))+s.memories.filterNot { it.id==m.id || it.word==m.word.trim() })}
                        editing=null
                    }
                    LinkButton("取消"){editing=null}
                }
            }
        }}
        if(d.memories.isEmpty() && editing==null) item { Sheet{Blank(R.drawable.ic_brain_circuit,"还没有偏好","添加关注的课程、活动或联系人。","添加记忆"){editing=Memory(word="")}} }
        items(d.memories,key={it.id}) { m->
            Sheet {
                Row(verticalAlignment=Alignment.CenterVertically){
                    Column(Modifier.weight(1f)) {
                        Lead(m.word);Note((if(m.prefer)"优先关注"else "降低关注")+"  "+m.note)
                    }
                    IconTap(R.drawable.ic_square_pen,"编辑记忆"){editing=m}
                    IconTap(R.drawable.ic_trash_2,"删除记忆",colors.error){
                        u.confirm("删除记忆","不再根据“${m.word}”调整相关性。","删除"){u.change{it.copy(memories=it.memories-m)};if(editing?.id==m.id)editing=null}
                    }
                }
            }
        }
    }
}
@Composable fun Appearance(u:Hub) {
    Form("外观",u::back) {
        FormBlock("显示模式") {
            Choices(listOf("跟随系统","浅色","深色"),u.d.options.theme){v->u.change{it.copy(options=it.options.copy(theme=v))}}
            Image(painterResource(if(dark)R.drawable.campus_night else R.drawable.campus),null,Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)),contentScale=ContentScale.FillWidth)
            Note("正文随系统字号调整，动画遵循手机的动画设置。")
        }
    }
}
@Composable fun Performance(u:Hub) {
    val a=u.d.ai
    fun change(op:(Intelligence)->Intelligence)=u.change{it.copy(ai=op(it.ai))}
    Form("性能与省电",u::back) {
        FormBlock("推理性能") {
            Choices(listOf("省电","均衡","高性能"),a.power){v->change{it.copy(power=v)}}
            Body(listOf("减少本地推理线程并缩短生成内容。","在响应时间和电量之间取得平衡。","增加可用的处理器线程，可能加快耗电和发热。")[a.power])
            Note("课表、通知和提醒不依赖模型。简单查询优先用手机上的规则完成。")
        }
        FormBlock("后台限制") {
            Toggle("仅充电时批量分析",a.charging){v->change{it.copy(charging=v)}}
            Toggle("低电量暂停自动分析",a.pauseLow){v->change{it.copy(pauseLow=v)}}
            Toggle("仅无线局域网下载模型",a.wifi,"也会暂停正在下载的模型。"){v->change{it.copy(wifi=v)}}
        }
    }
}
@Composable fun Diagnostics(u:Hub) {
    val d=u.d
    val s=d.stat()
    val runtime=Runtime.getRuntime()
    val used=(runtime.totalMemory()-runtime.freeMemory())/1048576
    val memory=ActivityManager.MemoryInfo().also {u.app.getSystemService(ActivityManager::class.java).getMemoryInfo(it)}
    Form("开发者诊断",u::back){
        FormBlock("今天的处理记录"){
            listOf("收到消息" to s.received,"合并重复" to s.merged,"规则排除" to s.rejected,
                "模型分析" to s.analyzed,"自动待办" to s.tasks,"最近推理耗时" to "${s.latency} 毫秒",
                "接口调用" to s.calls,"接口用量" to "${s.tokens} 个词元","其中估算" to "${s.estimated} 个词元",
                "接口预估费用" to "¥ %.5f".format(Locale.ROOT,s.cost),"应用堆内存" to "$used MB","可用内存" to "${memory.availMem/1048576} MB"
            ).forEach { (k,v)->Row(Modifier.fillMaxWidth()) { Body(k,Modifier.weight(1f));Lead(v.toString()) } }
        }
        FormBlock("采集与提醒") {
            Body("通知采集  "+if(d.capture.listener)"已配置，请核对来源状态"else "关闭")
            Body("下一次提醒  "+timestamp(d.alarm.next))
            Note(d.alarm.problem.ifBlank { "暂无调度错误" })
            d.feeds.filter {it.failure.isNotBlank()}.forEach{ Note(it.title+" · "+it.failure,color=colors.tertiary) }
            LinkButton("检查后台权限"){u.open(Dest.STATUS)}
        }
        FormBlock("重要消息识别评测") { Body(d.evaluate());Note("按实际人工标注计算。没有重要样本时，召回率和漏报率无法计算。") }
        FormBlock("脱敏错误记录") {
            if(s.errors.isEmpty())Note("今天没有错误记录") else s.errors.forEach {Note(it)}
        }
        Action("关闭开发者模式",modifier=Modifier.fillMaxWidth(),secondary=true){u.save(){it.copy(options=it.options.copy(debug=false))}}
    }
}
@Composable fun About(u:Hub) {
    val context=LocalContext.current
    var license by remember { mutableStateOf("") }
    Form("关于理小伴",u::back) {
        Sheet {
            Column(Modifier.fillMaxWidth(),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=gap){
                Fish(100)
                Title("理小伴")
                Note("版本 ${BuildConfig.VERSION_NAME}  ·  个人测试版")
            }
            Spacer(Modifier.height(16.dp))
            Body("独立开发的校园助手，未获学校官方背书。课程和截止时间请以学校或老师的原始通知为准。")
        }
        FormBlock("开发选项"){
            Toggle("开发者模式",u.d.options.debug,"显示本机诊断、模型评测和脱敏错误。"){v->u.change { it.copy(options=it.options.copy(debug=v)) }}
        }
        FormBlock("开源许可") {
            val files=remember { context.assets.list("licenses").orEmpty().sorted() }
            files.forEach { f->LinkButton(f.substringBeforeLast('.')){license=f} }
        }
    }
    if(license.isNotBlank()) {
        val paragraphs by produceState<List<String>?>(null,license){
            value=withContext(Dispatchers.IO){
                runCatching{
                    context.assets.open("licenses/$license").bufferedReader().useLines { lines->
                        lines.chunked(28).map { it.joinToString("\n") }.toList()
                    }
                }.getOrDefault(listOf("无法打开此许可文件"))
            }
        }
        AlertDialog(onDismissRequest={license=""},title={Lead(license.substringBeforeLast('.'))},text={
            val loaded=paragraphs
            if(loaded==null)CircularProgressIndicator()
            else LazyColumn(Modifier.heightIn(max=480.dp)){
                items(loaded){Note(it)}
            }
        },confirmButton={LinkButton("关闭"){license=""}})
    }
}
