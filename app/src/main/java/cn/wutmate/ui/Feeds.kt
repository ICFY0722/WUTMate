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


import android.content.Intent
import androidx.core.net.toUri
import cn.wutmate.data.Vault
import cn.wutmate.sources.CampusSync

import cn.wutmate.ai.lanGranted
import cn.wutmate.sources.Jobs
import android.os.Build

private fun Hub.browser(url:String) {
    if(!url.startsWith("https://") && campusPages.none{it.url==url})return
    runCatching{app.startActivity(Intent(Intent.ACTION_VIEW,url.toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))}
        .onFailure{toast("未找到可打开链接的浏览器")}
}
private fun Hub.syncNow(id:String) = work("正在同步来源"){
    toast(CampusSync.sync(app,id))
}
@Composable private fun ActivityReport(f:Feed) {
    if(f.failure.isNotEmpty())Note("${timestamp(f.lastAttempt)}  ${f.failure}",color=colors.error)
    Note(if(f.lastOk==0L)"暂无成功同步记录"else "上次成功  ${timestamp(f.lastOk)}")
    if(f.report.isNotBlank())Note(f.report)
}
private data class Entrance(val title:String,val url:String,val reason:String)
private val officialSites=listOf(
    Entrance("智慧理工大","https://zhlgd.whut.edu.cn/","个人服务需要身份认证。此网页入口不保存登录密码。"),
    Entrance("智慧学工","https://talent.whut.edu.cn/","个人办理结果需要本人授权。学工部的公开公告可在上方订阅。"),
    Entrance("图书馆","https://lib.whut.edu.cn/","个人借阅信息需要本人登录，可接收符合规则的图书馆邮件。"),
    Entrance("学生服务目录","https://www.whut.edu.cn/ksfw/xs/","核对学校发布的本科生院、学工部、校历等入口。"),
    Entrance("统一消息平台","https://nic.whut.edu.cn/service_guides/data/202609/t20260904_1415708.html","校方提供平台接入申请流程，尚无本应用的个人收件箱授权。")
)

internal fun List<Feed>.syncSummary():String {
    if(isEmpty())return "开启后自动收取学校、学院与学工通知"
    val ok=count{it.lastOk>0 && it.failure.isEmpty() && !it.incomplete}
    val issues=count{it.failure.isNotEmpty() || it.incomplete}
    val waiting=size-ok-issues
    return buildList {
        if(ok>0)add("$ok 个已同步")
        if(waiting>0)add("$waiting 个等待同步")
        if(issues>0)add("$issues 个待重试")
    }.joinToString(" · ")
}
@Composable fun Feeds(u:Hub) {
    val d=u.d
    val sites=remember(d.feeds){d.webFeeds()}
    val all=sites.size==campusPages.size && sites.all{it.detailed}
    var selected by rememberSaveable{mutableStateOf("")}
    var permissionVersion by remember {mutableIntStateOf(0)}
    val permission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){ok->
        permissionVersion++
        if(ok)u.change("已授权，正在检查校园网",{Jobs.enqueueDue(u.app,false)}){s->
            val f=campusPages.first{it.localOnly}.at(s)
            if(f.enabled)s.feed(f.copy(lastAttempt=0,failure="")) else s
        } else u.toast("校内栏目暂不可用，其他栏目仍会同步")
    }
    fun allowNetwork(){
        if(Build.VERSION.SDK_INT>=37 && !u.app.lanGranted())
            permission.openSystem(u.app,"android.permission.ACCESS_LOCAL_NETWORK")
    }
    fun activate(pages:List<CampusPage>,text:String) {
        val local=pages.any{it.localOnly}
        val about=buildList {
            add("手机将定期连接武汉理工大学的 ${pages.size} 个栏目，收取标题、日期、出处和近期正文摘录。内容保存在本机，不代填校方密码。")
            if(pages.any{it.plain})add("其中 ${pages.count{it.plain}} 个使用校方公布的 HTTP 地址，传输未加密，请核对重要事项。")
            if(local)add("综合信息网需要校园网。连上后还会尝试补收已订阅栏目中指向校内网的近期正文。系统可能申请本地网络权限，可稍后授权。")
            add("不会自动更改课表。可以逐个暂停或全部关闭。")
        }.joinToString("\n\n")
        u.confirm(text,about,"开启同步"){
            u.change("订阅已保存，联网后自动收取",{if(local)allowNetwork()}){it.subscribe(pages,true)}
        }
    }
    val localEnabled=sites.any{it.id=="web:portal"}
    val hasLocal=remember(permissionVersion,u.tick){u.app.lanGranted()}
    val groups=CampusGroup.entries
    PageList("学校网站与平台",u::back) {
        item {
            FormBlock(if(sites.isEmpty())"自动收取学校信息" else "已订阅 ${sites.size} 个栏目") {
                if(sites.isEmpty()) {
                    Body("一次开启，学校和学院的新通知会出现在「消息」。回到校园网后，手机会再检查综合信息网。")
                    Note("${campusPages.size-1} 个公开栏目 · 1 个校内入口。个人账号与私聊不在订阅范围内。")
                } else {
                    Body(sites.syncSummary())
                    val last=sites.maxOf{it.lastOk}
                    if(last>0)Note("最近一次成功  ${timestamp(last)}")
                    if(localEnabled)Note("综合信息网需校园网。网络或权限不足时，其他栏目仍会同步。")
                }
                if(!all)Action("一键订阅全部栏目",R.drawable.ic_radio,Modifier.fillMaxWidth()){
                    activate(campusPages,"订阅学校信息")
                }
                if(sites.isNotEmpty()){
                    Action("立即同步已订阅栏目",R.drawable.ic_refresh_cw,Modifier.fillMaxWidth(),secondary=!all){
                        u.work("正在收取学校信息"){u.toast(CampusSync.refreshWeb(u.app).describe())}
                    }
                    if(localEnabled && !hasLocal)Action("授权本地网络",secondary=true){allowNetwork()}
                    LinkButton("暂停全部网站同步"){
                        u.confirm("暂停网站同步","保留已收到的消息，停止学校网站的后台收取。邮箱和通知使用权独立管理。","暂停"){
                            u.change("网站同步已暂停"){it.subscribe(campusPages,false)}
                        }
                    }
                }
            }
        }
        item{FormBlock("同步间隔"){
            val intervals=listOf(1,3,6,12,24)
            Choices(intervals.map{"$it 小时"},intervals.indexOf(d.capture.webHours)){idx->
                u.change("已更新同步间隔"){it.copy(capture=it.capture.copy(webHours=intervals[idx]))}
            }
            Note("对已订阅栏目和已授权邮箱生效。新版订阅首轮收取列表，七天前的内容放入归档。系统省电时可能延迟。")
        }}
        item {Heading("分组订阅")}
        for(group in groups) {
            val pages=campusPages.filter{it.group==group}
            val active=pages.map{it.at(d)}.filter{it.enabled}
            val open=selected==group.name
            item(key="group-"+group.name) {
                Sheet(pad=0) {
                    MenuItem(when(group){
                        CampusGroup.GENERAL->R.drawable.ic_globe
                        CampusGroup.COLLEGE->R.drawable.ic_book_open
                        CampusGroup.STUDY->R.drawable.ic_calendar_days
                        CampusGroup.ADVANCED->R.drawable.ic_book_open
                        CampusGroup.LIFE->R.drawable.ic_bell
                        CampusGroup.INTRANET->R.drawable.ic_radio
                    },group.label,if(active.isEmpty())when(group){
                        CampusGroup.GENERAL->"公告、学校动态、理工资讯、讲座"
                        CampusGroup.COLLEGE->"教学、学工、学术与学生活动"
                        CampusGroup.STUDY->"本科生院、学工部、校团委、校历"
                        CampusGroup.ADVANCED->"研究生招生、培养管理、出国与交流"
                        CampusGroup.LIFE->"校医院、财务、保卫、网络、后勤与住房"
                        CampusGroup.INTRANET->"仅限校园网可访问的无登录列表"
                    } else active.syncSummary(),trailing="${active.size} / ${pages.size}"){
                        selected=if(open)"" else group.name
                    }
                    if(open) {
                        Div()
                        Wrap(Modifier.padding(horizontal=10.dp)) {
                            if(active.size<pages.size || active.any{!it.detailed})
                                LinkButton("订阅本组"){activate(pages,"订阅${group.label}")}
                            if(active.isNotEmpty())LinkButton("暂停本组"){u.change("本组已暂停"){it.subscribe(pages,false)}}
                        }
                    }
                }
            }
            if(open)items(pages,key={it.id}){page->
                val f=page.at(d)
                Sheet {
                    Toggle(page.title,f.enabled,when{
                        page.localOnly->"校园网 · 仅校内可访问的列表"
                        page.plain->"HTTP · 未加密，勿输入账号"
                        else->"HTTPS · 公开列表"
                    }){v->
                        if(v)activate(listOf(page),"订阅${page.title}") else u.change("已暂停"){it.subscribe(listOf(page),false)}
                    }
                    if(f.enabled || f.lastAttempt!=0L)ActivityReport(f)
                    if(f.enabled && !f.detailed)LinkButton("从标题订阅升级到正文摘录"){activate(listOf(page),"收取正文摘录")}
                    Wrap {
                        if(f.enabled)LinkButton("立即同步"){u.syncNow(f.id)}
                        LinkButton("核对栏目"){u.browser(page.url)}
                    }
                }
            }
        }
        item{Heading("其他授权渠道")}
        item{Sheet(pad=0){
            AcademicMenu(u)
            Div()
            IwutMenu(u)
            Div()
            MenuItem(R.drawable.ic_mail,"校园邮箱","同步指定发件人的邮件标题"){u.open(Dest.SYNC_MAIL)}
            Div()
            MenuItem(R.drawable.ic_bell_ring,"系统通知","选择应用和允许的群聊"){u.open(Dest.SOURCES)}
        }}
        item{Heading("其他校方服务")}
        item{Note("下列入口不参与自动订阅，访问个人账户仍需平台授权。")}
        items(officialSites){e->Sheet(pad=0){MenuItem(R.drawable.ic_external_link,e.title,e.reason){u.browser(e.url)}}}
    }
}

@Composable fun MailScreen(u:Hub) {
    val vault=remember{Vault(u.app)}
    val f=u.d.mailFeed()
    var savedAccount by remember{mutableStateOf("")}
    var account by remember{mutableStateOf("")}
    var secret by remember{mutableStateOf("")}
    var senders by remember{mutableStateOf("")}
    var loaded by remember{mutableStateOf(false)}
    var error by remember{mutableStateOf("")}
    val has=vault.contains(MAIL_ID)
    GuardSecrets(u,has||account.isNotBlank()||secret.isNotBlank()||senders.isNotBlank())
    LaunchedEffect(Unit){
        try{
            if(has){
                val old=withContext(Dispatchers.IO){codec.decodeFromString<MailAccess>(vault.read(MAIL_ID))}
                account=old.account; savedAccount=old.account; senders=old.senders.joinToString("\n")
            }
        }catch(e:Exception){error="原有授权无法解密，请移除后重新填写。"}
        finally{loaded=true}
    }
    fun authorize(){
        u.confirm("授权只读同步","使用学校指南中的网易加密服务连接收件箱。只读取最近三十天中选定发件人的标题、发件地址和日期，不改变已读状态。手机会定期同步。","授权并同步"){
            u.work("正在验证邮箱设置") {
                val target=account.trim()
                val list=senders.words().map{it.lowercase()}.distinct()
                val keep=secret.isBlank()&&savedAccount.isNotBlank()&&target==savedAccount
                val data=withContext(Dispatchers.IO) {
                    MailAccess(target,list,if(keep)codec.decodeFromString<MailAccess>(vault.read(MAIL_ID)).secret else secret)
                }
                val invalid=runCatching{data.validate()}.exceptionOrNull()
                if(invalid!=null){error=invalid.message.orEmpty();return@work}
                val old=u.repo.load().mailFeed()
                // Pause the old identity before rotating its key and grant.
                u.repo.update{it.feed(it.mailFeed().copy(enabled=false))}
                withContext(Dispatchers.IO){vault.set(MAIL_ID,codec.encodeToString(MailAccess.serializer(),data))}
                secret="";error=""
                val feed=if(target==savedAccount)old else Data().mailFeed()
                savedAccount=target
                u.repo.update{it.feed(feed.copy(enabled=true,failure="",lastAttempt=0))}
                u.toast(CampusSync.sync(u.app,MAIL_ID))
            }
        }
    }
    Form("校园邮箱",u::back){
        FormBlock("只读收件箱"){
            Body("使用学校推荐的网易企业邮箱服务，通过加密连接读取白名单的邮件标题。无权发送、删除邮件或下载正文与附件。")
            Note("$MAIL_HOST · IMAP 加密端口 993\n每次最多核对近期 20 封匹配邮件。首次导入最新三封，超过七天的记录归档。")
            Wrap{
                LinkButton("校方设置指南"){u.browser("https://nic.whut.edu.cn/service_guides/mail/202609/P020260904319898563829.pdf")}
                LinkButton("打开校园邮箱"){u.browser("https://mail.whut.edu.cn/")}
            }
        }
        if(has||f.lastAttempt!=0L)FormBlock("同步状态") {
            Body(if(f.enabled&&has)"已授权，约每 ${u.d.capture.webHours} 小时同步" else "同步已暂停")
            ActivityReport(f)
            if(f.enabled&&has){
                Wrap{
                    LinkButton("立即同步"){u.syncNow(MAIL_ID)}
                    LinkButton("暂停同步"){u.change("同步已暂停"){it.feed(it.mailFeed().copy(enabled=false))}}
                }
            }
            LinkButton("移除邮箱授权",colors.error){
                u.confirm("移除邮箱授权","停止同步并删除保存在本机的配置和授权码，已导入的标题仍可单独删除。","移除"){
                    u.work("正在撤销本机授权"){
                        u.repo.update{it.copy(feeds=it.feeds.filterNot{row->row.id==MAIL_ID})}
                        withContext(Dispatchers.IO){vault.erase(MAIL_ID)}
                        account="";secret="";senders="";savedAccount="";error=""
                        u.toast("已移除邮箱授权")
                    }
                }
            }
        }
        if(loaded)FormBlock("账号与范围"){
            Field("学校邮箱地址",account,hint="只支持以 @whut.edu.cn 结尾的学校邮箱。",max=180){account=it;secret=""}
            Field("客户端授权码或专用密码",secret,secret=true,max=256,
                hint=if(has&&account==savedAccount&&account.isNotEmpty())"已在本机加密保存，留空沿用。"else "先在邮箱中开通客户端访问。请勿填写统一身份认证密码。"){secret=it}
            Field("允许的发件邮箱",senders,lines=3,max=1600,hint="每行一个完整邮箱，最多八个，不支持通配符。"){senders=it}
            Note("发件地址可能被冒用。请打开校园邮箱核对正文，不要仅凭标题操作。授权码与白名单不进入备份。")
            if(error.isNotEmpty())Note(error,color=colors.error)
            Action("保存授权并同步",R.drawable.ic_mail,Modifier.fillMaxWidth(),click=::authorize)
        }
    }
}
