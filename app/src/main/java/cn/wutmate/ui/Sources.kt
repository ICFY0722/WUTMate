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


import android.provider.Settings
import cn.wutmate.notify.*
import cn.wutmate.sources.*

@Composable fun Sources(u:Hub) {
    val d=u.d
    val context=LocalContext.current
    val watching=d.capture.observing(u.tick)
    val grant=context.hasListener()
    val connected=Listener.connected&&grant&&d.capture.listener
    val feedMap=chatPackages+d.feeds.filter{it.type=="app"}.associate{it.id.removePrefix("app:") to it.title}
    PageList("消息来源",u::back){
        item {
            FormBlock("系统通知访问") {
                Body("仅处理授权后出现的新通知。聊天应用必须明确标为群聊且提供群名。私聊、来源不明及受保护的通知不会保存。")
                Toggle("允许本机采集",d.capture.listener,"关闭后不再读取通知。系统授权可随时独立撤销。"){v->
                    u.change {it.copy(capture=it.capture.copy(listener=v,observeFrom=if(v)it.capture.observeFrom else 0))}
                }
                Note(when { !grant->"系统未授权"; !d.capture.listener->"已授权，应用内采集关闭"; !connected->"等待系统连接，可能需要重新授权";else->"系统监听已连接" },
                    color=if(connected)colors.secondary else colors.tertiary)
                Action(if(grant)"管理系统授权"else "打开通知使用权",R.drawable.ic_shield_check,secondary=true){
                    if(!context.openSettings(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))context.appSettings()
                }
            }
        }
        item {
            Sheet(pad=0) {
                MenuItem(R.drawable.ic_radio,"观察与筛选",if(watching)"观察中 · 已发现 ${d.observations.size} 个来源" else "七天观察、群组和关键词规则"){u.open(Dest.DISCOVERY)}
                Div()
                MenuItem(R.drawable.ic_globe,"学校网站与平台",d.webFeeds().syncSummary(),colors.secondary){u.open(Dest.FEEDS)}
                Div()
                MenuItem(R.drawable.ic_mail,"邮箱同步",d.feeds.find{it.type=="mail"}?.let{if(!it.enabled)"已暂停"else it.failure.ifBlank{"上次成功 "+timestamp(it.lastOk)}}?:"未配置 · 只读取授权范围",colors.tertiary){u.open(Dest.SYNC_MAIL)}
            }
        }
        item { Heading("应用白名单") }
        item { Note("开关表示允许接收，不代表登录对应平台。应用可能折叠或隐藏群聊信息。微信公众号、私有教务平台请主动分享或导入。") }
        items(feedMap.entries.toList(),key={it.key}) { (pkg,name)->
            val f=d.appFeed(pkg,name)
            val blocked=pkg in d.capture.blockedApps
            Sheet {
                Toggle(name,f.enabled&&!blocked,when{
                    blocked->"已列入黑名单"
                    !f.enabled->"未启用"
                    !connected->"等待采集授权或系统连接"
                    f.failure.isNotEmpty()->f.failure
                    f.lastOk==0L->"已启用，等待可识别的通知"
                    else->"上次接收 ${timestamp(f.lastOk)}"
                },enabled=!blocked){v->u.change {it.feed(f.copy(enabled=v))}}
                Note(when(pkg){
                    IWUT_PACKAGE->"课程和考试提醒、课表变动。新成绩只保留提示，不读取分数。仅指定群聊时不收取。"
                    "com.chaoxing.mobile"->"明确群聊，或标为日程、提醒的非聊天通知"
                    else->"仅系统明确标识的群通知"
                })
                LinkButton(if(blocked)"解除屏蔽" else "屏蔽此应用",if(blocked)colors.primary else colors.error){
                    u.change{it.copy(capture=it.capture.copy(blockedApps=if(blocked)it.capture.blockedApps-pkg else (it.capture.blockedApps+pkg).distinct()))}
                }
            }
        }
        item { Sheet(pad=0){MenuItem(R.drawable.ic_clipboard_paste,"手动导入","粘贴文字、图片、PDF、文本、表格"){u.open(Dest.ADD_NOTICE)}} }
    }
}
@Composable fun Discovery(u:Hub) {
    val d=u.d
    val c=d.capture
    val observing=c.observing(u.tick)
    val eligible=c.listener&&u.app.hasListener()
    var groups by rememberSaveable {mutableStateOf(c.groups.joinToString("\n"))}
    var block by rememberSaveable {mutableStateOf(c.blockedGroups.joinToString("\n"))}
    var contacts by rememberSaveable {mutableStateOf(c.contacts.joinToString("\n"))}
    var words by rememberSaveable {mutableStateOf(c.keywords.joinToString("，"))}
    var exclude by rememberSaveable {mutableStateOf(c.blockedWords.joinToString("，"))}
    var only by rememberSaveable {mutableStateOf(c.onlyGroups)}
    var auto by rememberSaveable {mutableStateOf(c.automaticTodo)}
    fun split(s:String)=s.lines().map { it.trim() }.filter{it.isNotEmpty()}.distinct()
    fun save(){
        if(only&&groups.isBlank()){u.toast("请先填写重点群聊");return}
        u.save("筛选规则已更新"){s->s.copy(capture=s.capture.copy(groups=split(groups),blockedGroups=split(block),contacts=split(contacts),
            keywords=words.words(),blockedWords=exclude.words(),onlyGroups=only,automaticTodo=auto))}
    }
    PageList("观察与筛选",u::back,actions={LinkButton("保存",onClick=::save)}){
        item {
            FormBlock("七天观察"){
                Body("只在本机统计可识别的群聊和学习平台通知。未加入白名单的群只统计群名和频次，正文不读取。七天后自动停止新增观察。")
                if(observing)Note("结束时间  ${timestamp(c.observeFrom+7*DAY)}")
                if(!eligible)Note("请先在消息来源开启采集并授予系统通知使用权。",color=colors.tertiary)
                Wrap {
                    Action(if(observing)"停止观察" else if(c.observeFrom>0)"重新观察" else "开始观察",enabled=eligible||observing) {
                        if(observing)u.change("已停止观察"){it.copy(capture=it.capture.copy(observeFrom=0))}
                        else u.confirm("开始七天观察","重新统计并覆盖上一轮观察数据。不会自动把推荐群加入白名单。","开始"){
                            u.change { it.copy(capture=it.capture.copy(observeFrom=now()),observations=emptyList()) }
                        }
                    }
                    if(d.observations.isNotEmpty())LinkButton("清除统计",colors.error){u.confirm("清除观察记录","已设置的偏好不会被清除。","清除"){u.change {it.copy(observations=emptyList())}}}
                }
            }
        }
        if(d.observations.isNotEmpty())item {Heading("来源推荐")}
        items(d.observations.sortedByDescending{it.score()},key={it.id}) { obs->
            Sheet {
                Lead(obs.group.ifEmpty{obs.label})
                Note("${obs.label} · ${obs.count} 次通知 · 活跃 ${obs.activeDays.size} 天")
                Note("校园 ${obs.campus} · 重要 ${obs.important} · 课程相关 ${obs.course}\n最近一次 ${timestamp(obs.last)}")
                if(obs.score()>=5)Pill("建议关注",colors.secondary)
                val f=d.appFeed(obs.pkg,obs.label)
                Wrap {
                    if(!f.enabled && obs.pkg !in c.blockedApps)LinkButton("加入应用白名单"){u.change("已允许此应用的可靠群通知"){it.feed(f.copy(enabled=true))}}
                    if(obs.group.isNotBlank()){
                        if(obs.group !in split(groups))LinkButton("重点关注"){groups=(split(groups)+obs.group).joinToString("\n");block=(split(block)-obs.group).joinToString("\n")}
                        if(obs.group !in split(block))LinkButton("屏蔽群聊",colors.error){block=(split(block)+obs.group).joinToString("\n");groups=(split(groups)-obs.group).joinToString("\n")}
                    }
                }
            }
        }
        item {
            FormBlock("群聊与关键词"){
                Toggle("只接收重点群",only,"开启后对其他群不读取正文。"){only=it}
                Field("重点群聊，每行一个完整群名",groups,lines=3,max=3000){groups=it}
                Field("屏蔽群聊，每行一个",block,lines=2,max=3000){block=it}
                Field("重点联系人，每行一个",contacts,lines=2,hint="仅匹配已获准群聊内的发送人。",max=2000){contacts=it}
                Field("关注关键词",words,lines=2,max=2000){words=it}
                Field("排除关键词",exclude,lines=2,hint="用逗号分开。重要提醒仍会保留供核对。",max=2000){exclude=it}
                Toggle("自动创建待办",auto,"只处理有依据、明确时限且没有歧义的任务。"){auto=it}
                Action("保存筛选规则",modifier=Modifier.fillMaxWidth(),click=::save)
            }
        }
    }
}
