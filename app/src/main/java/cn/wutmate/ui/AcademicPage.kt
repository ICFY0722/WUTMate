package cn.wutmate.ui

import android.annotation.SuppressLint
import android.webkit.*
import android.view.View
import android.view.autofill.AutofillManager
import android.provider.Settings
import android.content.Intent
import androidx.core.net.toUri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import cn.wutmate.ai.lanGranted
import cn.wutmate.sources.Jobs
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import cn.wutmate.R
import cn.wutmate.notify.canNotify
import cn.wutmate.notify.openSettings
import cn.wutmate.notify.appSettings
import cn.wutmate.domain.*
import kotlinx.coroutines.*

internal suspend fun Hub.showOfficeImport(){
    val summary=app.academic.refresh(oneTap=true)
    if(unlocked)confirm("教务导入结果",summary,"查看课表"){go(1)}
}

@Composable internal fun AcademicMenu(u:Hub){
    val s by u.app.academic.state.collectAsState()
    MenuItem(R.drawable.ic_shield_check,"学校账号",s.status()){u.open(Dest.ACADEMIC)}
}

@Composable private fun ProtectSchool(u:Hub,r:Route){
    DisposableEffect(r.uid){u.protect(r.uid,true);onDispose{u.protect(r.uid,false)}}
}

@Composable internal fun AcademicPage(u:Hub,r:Route){
    ProtectSchool(u,r)
    val sync=u.app.academic
    val s=sync.state.collectAsState().value
    if(r.id=="exams"){ExamAgenda(u,s);return}
    val report=s.gradeReport
    var term by remember{mutableStateOf<String?>(null)}
    var firstPass by remember{mutableStateOf(false)}
    val selected=term?.takeIf{it in report.terms}
    val summary=remember(report,selected,firstPass){report.summary(selected,firstPass)}
    if(r.id=="stats"){
        PageList("成绩统计",u::back){
            if(s.gradeTime==0L || s.grades.isEmpty())item{Sheet{Body("还没有可统计的成绩。教务同步后会自动计算。")}}
            else{
                item{
                    Note("上次成功  "+timestamp(s.gradeTime))
                    if(s.expired || s.attempt!=s.gradeTime)Note("以下为上次保存的结果",color=colors.tertiary)
                }
                gradeSections(report,summary,selected,firstPass,{term=it},{firstPass=it})
            }
        }
        return
    }
    if(r.id=="grades"){
        val hidden=u.d.options.lock || u.d.options.hideContent ||
            u.d.reminders.defaults[Channel.IMPORTANT]?.privateText==true
        var revealed by remember{mutableStateOf(false)}
        PageList("出分记录",u::back){
            if(s.grades.isNotEmpty())item{LinkButton("查看成绩统计"){u.open(Dest.ACADEMIC,id="stats")}}
            if(s.gradeHistory.isEmpty())item{Sheet{Body("暂无新成绩。首次查询只保存已有成绩，之后会记录新出分和成绩更正。")}}
            else if(hidden && !revealed)item{
                Sheet{Action("显示出分记录",R.drawable.ic_shield_check){revealed=true}}
            }else for(batch in s.gradeHistory){
                item{Heading(timestamp(batch.at)+" · ${batch.entries.size} 项")}
                items(batch.entries){entry->Sheet{Body(entry)}}
            }
        }
        return
    }
    if(r.id=="changes"){
        PageList("课表和考试变动",u::back){
            if(s.changes.isEmpty())item{Sheet{Body("暂无记录。同步后的自动补齐、未导入原因和校方变动都会显示在这里。")}}
            for(batch in s.changes){
                item{Heading(timestamp(batch.at)+" · "+batch.term+" · ${batch.size} 项")}
                if(batch.repaired.isNotEmpty() || batch.problems.isNotEmpty())item{Lead(batch.title)}
                items(batch.repaired+batch.problems+batch.entries){entry->
                    Sheet{
                        Lead(entry.substringBefore('\n'),color=when{
                            entry.startsWith("已补齐")->colors.primary
                            entry.startsWith("未导入") || entry.startsWith("本机日程未写入") || entry.contains(" · 未能更新")->colors.error
                            else->colors.onSurface
                        })
                        val body=entry.substringAfter('\n',"")
                        if(body.isNotEmpty())Body(body)
                    }
                }
            }
            item{LinkButton("查看本机课表"){u.go(1)}}
        }
        return
    }
    val enrolled by sync.passwordEnabled.collectAsState()
    val d=u.d
    val portal=intranetPage.at(d)
    var notifications by rememberSaveable{mutableStateOf(true)}
    var version by remember {mutableIntStateOf(0)}
    val local=remember(version,u.tick){u.app.lanGranted()}
    val allowed=remember(version,u.tick){u.app.canNotify()}
    val askAlerts=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){ok->
        version++
        if(!ok)u.toast("变动仍可在学校账号中查看")
    }
    fun requestAlerts(){
        if(android.os.Build.VERSION.SDK_INT>=33 && !u.app.canNotify())
            askAlerts.openSystem(u.app,android.Manifest.permission.POST_NOTIFICATIONS)
    }
    var alertAfterLan by rememberSaveable{mutableStateOf(false)}
    val permission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){ok->
        version++
        if(ok)u.change("已授权本地网络",{Jobs.enqueueDue(u.app,false)}){s->
            val feed=intranetPage.at(s)
            if(feed.enabled)s.feed(feed.copy(lastAttempt=0,failure="")) else s
        }else u.toast("教务登录仍可使用，校内通知可稍后授权")
        if(alertAfterLan){alertAfterLan=false;requestAlerts()}
    }
    fun grantLan(){
        if(!u.app.lanGranted())permission.openSystem(u.app,"android.permission.ACCESS_LOCAL_NETWORK")
    }
    var awaiting by rememberSaveable{mutableStateOf(false)}
    var afterLogin by rememberSaveable{mutableStateOf(false)}
    LaunchedEffect(portal.enabled,s.linked,s.expired,u.busy,afterLogin){
        if(afterLogin && s.linked && !s.expired && (!awaiting || portal.enabled) && u.busy.isBlank()){
            afterLogin=false
            if(awaiting && !u.app.lanGranted()){
                alertAfterLan=s.changeAlerts || s.gradeAlerts
                grantLan()
            }else if(s.changeAlerts || s.gradeAlerts)requestAlerts()
            awaiting=false
        }
    }
    var tab by rememberSaveable{mutableIntStateOf(if(r.id=="exam-review")1 else 0)}
    var reveal by remember{mutableStateOf(false)}
    val exam=tab==1
    val rows=when(tab){0->s.lessons;1->s.exams;else->emptyList()}
    val additions=remember(s,d.courses,d.term,tab){if(tab==2)emptyList() else s.additions(d,exam)}
    val review=remember(s.reviewLocal,d.courses){
        val ids=s.reviewLocal.toHashSet()
        d.courses.filter{it.id in ids}.sortedBy{it.onDay}
    }
    val fresh=remember(additions){additions.mapTo(hashSetOf()){it.id}}
    val conflict=remember(additions,d.courses,d.term){
        val days=additions.groupBy{it.onDay}
        additions.filter { c->d.conflicts(c).isNotEmpty() ||
            days.getValue(c.onDay).any{it.id!=c.id && it.end>c.start && it.start<c.end}
        }.mapTo(hashSetOf()){it.id}
    }
    var picked by remember(s,tab,fresh,conflict){mutableStateOf(fresh-conflict)}
    fun login(){
        val subscribe=notifications && !portal.enabled
        val extra=if(subscribe)"同时独立开启综合信息网订阅，使用未加密的校方 HTTP 地址，退出教务后仍可收取。请核对重要事项。" else ""
        u.confirm("登录并开启教务同步","仅在校方页面登录本人本科账号。登录后自动把本学期课表和考试加入本机日程，约每 3 小时同步新增、调课和考试变动，并查询成绩。允许通知后会显示补齐明细、未导入原因、变动详情、新出分的课程和成绩，可在隐私设置隐藏。自动补齐遗漏，时间重叠的不同日程可并存。手动修改、删除和撤销会保留。可随时暂停或在修改记录撤销。教务会话失效时可通过校方统一认证自动恢复。仅在另行开启密码自动登录后，才会加密保存你提供的密码。教务缓存加密留在本机，退出时清除。请遵守学校的账号和数据使用规定。$extra","继续登录"){
            afterLogin=true
            awaiting=subscribe
            u.open(Dest.SCHOOL_LOGIN,id=if(subscribe)"portal" else "")
        }
    }
    PageList("学校账号",u::back,actions={
        if(s.linked && !s.expired)IconTap(R.drawable.ic_refresh_cw,"刷新教务"){
            u.work("正在同步教务"){u.toast(sync.refresh())}
        }
    }){
        item {
            FormBlock("武汉理工大学 · 本科教务"){
                if(s.linked && !s.auto && (!s.expired || s.canRecover())){
                    Action("一键导入课表和考试",R.drawable.ic_import,Modifier.fillMaxWidth()){
                        u.work("正在查询课程和考试"){
                            u.showOfficeImport()
                        }
                    }
                    Note("本次同步新增和可确认的变动，保留手动修改。可在修改记录撤销。")
                }
                if(!s.linked || s.expired){
                    Body(when{
                        s.expired && s.canRecover()->"正在等待恢复教务登录。已保存的结果仍可查看。"
                        s.expired->"学校需要本人确认。已保存的数据仍可离线查看。"
                        else->"登录后自动导入课表和考试，持续同步变动，并查询历次成绩。"
                    })
                    Note("教务登录过期时先尝试统一认证。学校要求验证时，可用手机密码管理器填入已保存的账号和密码。")
                    if(!portal.enabled)Toggle("同时收取校内通知",notifications,"登录成功后订阅综合信息网。需要校园网及本地网络权限。"){notifications=it}
                    if(s.issue==CHALLENGE)Action("继续校方验证",R.drawable.ic_shield_check,Modifier.fillMaxWidth()){
                        u.open(Dest.SCHOOL_LOGIN,id="verify")
                    }else Action(if(s.expired)"重新登录" else "登录学校账号",R.drawable.ic_shield_check,Modifier.fillMaxWidth()){login()}
                }else{
                    Lead(s.term+" 学期")
                    Toggle("自动同步教务",s.auto,"连上校园网后自动核对课表和考试，平时约每 3 小时同步。从最近任务划掉应用后仍可触发。系统省电可能延后，强行停止后需重新打开。"){v->
                        u.work{sync.automatic(v)}
                    }
                    if(s.periodicAllowed() && s.hasCalendarBacklog()){
                        Note(when{
                            s.waitingForNetwork->"等待联网，连接校园网后会自动补查"
                            s.retryAllowed()->"有未完成的导入，正在等待自动重试。连接校园网时会提前检查。"
                            else->"仍有未完成项，连接校园网或下次同步时继续核对"
                        },color=colors.tertiary)
                    }
                    if(s.calendarAt>0){
                        Note("课表和考试  "+timestamp(s.calendarAt))
                        Body(s.calendarSummary)
                        LinkButton("查看修改记录"){u.open(Dest.HISTORY)}
                    }
                    Toggle("自动恢复登录",s.recover,"优先使用仍有效的统一认证。关闭也会删除自动登录密码。"){v->
                        u.work{sync.recovery(v)}
                    }
                    if(s.lastRecovered>0)Note("上次自动恢复  "+timestamp(s.lastRecovered))
                    Note("最近尝试  "+timestamp(s.attempt))
                }
                if(s.linked){
                    Toggle("课表和考试变动通知",s.changeAlerts,"自动补齐、未导入原因和校方变动合并提醒。点开查看每一项的时间、地点和座位。"){v->
                        u.work{sync.changeAlerts(v)}
                        if(v)requestAlerts()
                    }
                    Toggle("成绩发布通知",s.gradeAlerts,"首次同步后，新出分和更正会显示课程名与成绩。锁屏时隐藏，可在隐私设置隐藏详情。"){v->
                        u.work{sync.gradeAlerts(v)}
                        if(v)requestAlerts()
                    }
                    if((s.changeAlerts || s.gradeAlerts) && !allowed){
                        Note("系统通知未开启，变动仅保存在应用内。",color=colors.tertiary)
                        Wrap{
                            if(android.os.Build.VERSION.SDK_INT>=33)LinkButton("允许通知"){requestAlerts()}
                            LinkButton("通知设置"){if(!u.app.openSettings(Settings.ACTION_APP_NOTIFICATION_SETTINGS))u.app.appSettings()}
                        }
                    }
                    Wrap{
                        LinkButton("查看变动记录"){u.open(Dest.ACADEMIC,id="changes")}
                        LinkButton("查看出分记录"){u.open(Dest.ACADEMIC,id="grades")}
                        LinkButton("成绩统计"){u.open(Dest.ACADEMIC,id="stats")}
                    }
                }
                if(s.mayEnroll() || enrolled){
                    Toggle("密码自动登录",enrolled,if(enrolled)"已在本机加密保存。验证失败后暂停，不会反复提交。" else "统一认证也失效时，用本人学号和密码登录一次。"){
                        if(it)u.open(Dest.SCHOOL_PASSWORD)
                        else u.confirm("关闭密码自动登录","立即删除本机保存的学校账号密码。已登录的教务会话仍可使用。","关闭并删除"){
                            u.work("正在删除"){sync.forgetPassword();u.toast("已删除自动登录密码")}
                        }
                    }
                    if(enrolled && s.mayEnroll())LinkButton("更新自动登录密码"){u.open(Dest.SCHOOL_PASSWORD)}
                }
                if(s.expired && s.canRecover())LinkButton("立即尝试恢复"){
                    u.work("正在恢复登录"){u.toast(sync.refresh())}
                }
                if(s.issue.isNotBlank() && !(s.expired && s.canRecover())){
                    Note(s.issue,color=colors.error)
                    if(s.linked && !s.expired && (s.partialAuth || "认证" in s.issue))LinkButton("重新验证学校账号"){login()}
                }
                if(s.linked || s.expired || s.issue.isNotBlank()){
                    LinkButton("退出并清除教务缓存",colors.error){
                        u.confirm("退出学校账号","移除本应用的学校登录、保存的密码和教务查询结果，停止自动同步。保留已导入的课程、考试和独立订阅的校内通知。","退出"){
                            u.work("正在退出"){sync.clear();reveal=false;u.toast("已退出学校账号")}
                        }
                    }
                }
            }
        }
        item {
            Sheet(pad=0){
                MenuItem(R.drawable.ic_radio,"校内通知",when{
                    !portal.enabled->"开启综合信息网，连接校园网后自动收取"
                    portal.failure.isNotBlank()->portal.failure
                    portal.lastOk>0->"上次成功  "+timestamp(portal.lastOk)
                    else->"已订阅 · 等待校园网"
                },colors.secondary){u.open(Dest.FEEDS)}
                if(portal.enabled && !local)Box(Modifier.padding(horizontal=12.dp)){
                    LinkButton("允许本地网络以收取校内通知"){grantLan()}
                }
            }
        }
        if(s.linked){
            if(review.isNotEmpty())item{Heading("保留的本机日程 · 请核对")}
            items(review){c->
                Sheet(onTap={u.open(Dest.COURSE_INFO,c.id,c.onDay)}){
                    Lead(c.name)
                    Note("${date(c.onDay)}  ${clock(c.start)}–${clock(c.end)}  ${c.place}")
                }
            }
            item{Choices(listOf("课表","考试","成绩"),tab){tab=it;reveal=false}}
            val last=when(tab){0->s.lessonTime;1->s.examTime;else->s.gradeTime}
            item{
                Sheet {
                    if(last==0L)Body("尚未获取到本项数据") else {
                        Note("上次成功  "+timestamp(last))
                        if(last!=s.attempt || s.expired)Note("以下为上次保存的结果",color=colors.tertiary)
                        if(tab==2){
                            Body("共 ${s.grades.size} 条成绩 · 仅本机可见")
                            if(s.grades.isNotEmpty())LinkButton(if(reveal)"隐藏成绩" else "查看成绩"){reveal=!reveal}
                        }else{
                            Body(if(exam)"已安排 ${rows.size} 场 · 待核实 ${s.unscheduled.size} 项" else "本学期共 ${rows.size} 个课次")
                            if(!exam)Note(if(d.term.slots==defaultPeriods())"按本科教务 16 节作息换算，调休请核对校方通知。" else "按自定义作息换算，共 ${d.term.slots.size} 节。")
                            if(fresh.isNotEmpty()){
                                Note("新记录 ${fresh.size} 条，冲突 ${conflict.size} 条。仅预选无冲突项。原课次不会自动移除。")
                                Action("加入本机课表 · ${picked.size} 条",Modifier.fillMaxWidth(),enabled=picked.isNotEmpty()){
                                    val chosen=picked
                                    u.confirm("核对日程","加入 ${chosen.size} 条，含 ${chosen.intersect(conflict).size} 条时间冲突。请核对调课和考场变化，原有安排需单独修改。可在「修改记录」撤销。","确认加入"){
                                        u.work("正在保存"){sync.apply(s,d,exam,chosen);u.toast("已加入课表")}
                                    }
                                }
                                Wrap{
                                    LinkButton("只选无冲突项"){picked=fresh-conflict}
                                    LinkButton("取消全选"){picked=emptySet()}
                                }
                            }
                        }
                    }
                }
            }
            if(tab==0 && s.skippedLessons.isNotEmpty()){
                item{Heading("未能排入课表 · ${s.skippedLessons.size} 条")}
                items(s.skippedLessons){name->Sheet{Body(name)}}
            }
            if(exam && s.unscheduled.isNotEmpty()){
                item{Heading("时间待定或需核对")}
                items(s.unscheduled){item->Sheet{Body(item)}}
            }
            if(tab==2 && reveal)gradeSections(report,summary,selected,firstPass,{term=it},{firstPass=it})
            items(rows,key={it.id}){c->
                Sheet{
                    Lead(c.name)
                    Body("${date(c.onDay)}  ${weekName(c.onDay)}  ${clock(c.start)}–${clock(c.end)}")
                    Note(listOf(c.place,c.teacher,c.memo).filter{it.isNotBlank()}.joinToString(" · "))
                    if(c.id in s.protectedSources)Note("已保留本机安排，请核对教务变动",color=colors.tertiary)
                    if(c.id in fresh)Toggle(if(c.id in conflict)"时间冲突，核对后选择" else "加入课表",c.id in picked){yes->
                        picked=if(yes)picked+c.id else picked-c.id
                    }
                }
            }
        }
    }
}

@Composable internal fun SchoolPassword(u:Hub,r:Route){
    ProtectSchool(u,r)
    var number by remember{mutableStateOf("")}
    var secret by remember{mutableStateOf("")}
    val sync=u.app.academic
    val s by sync.state.collectAsState()
    val matching=number.isNotBlank() && stableHash("office-user|"+number.trim())==s.owner
    PageList("密码自动登录",u::back){
        item{
            FormBlock("武汉理工大学 · 统一身份认证"){
                Body("先使用已有登录。统一认证过期后，在校方登录页自动填写并提交一次。遇到验证或登录失败就暂停。")
                Note("仅供本人使用。学号和密码通过手机密钥加密保存在本机，仅用于 zhlgd.whut.edu.cn。后台同步可在锁屏时使用。关闭此功能或退出学校账号即可删除。")
                Field("本人学号",number,error=if(number.isNotBlank()&&!matching)"请填写当前本科教务账号的学号" else "",max=40){number=it}
                Field("统一认证密码",secret,secret=true,max=128){secret=it}
                Note("保存时不验证密码。请先核对输入，并允许通知以便及时收取验证提醒。建议仅在有锁屏密码的个人手机上开启。")
                Action("同意并加密保存",Modifier.fillMaxWidth(),enabled=matching && secret.isNotBlank() && s.mayEnroll()){
                    val id=number
                    val value=secret
                    u.work("正在加密保存"){
                        sync.password(id,value)
                        secret=""
                        number=""
                        if(u.page.uid==r.uid)u.back()
                        u.toast("已开启密码自动登录")
                    }
                }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable internal fun SchoolLogin(u:Hub,r:Route) {
    ProtectSchool(u,r)
    var error by remember{mutableStateOf("")}
    var loading by remember{mutableStateOf(true)}
    var finished by remember{mutableStateOf(false)}
    var continued by remember{mutableStateOf(false)}
    var generation by remember{mutableIntStateOf(0)}
    var host by remember{mutableStateOf("zhlgd.whut.edu.cn")}
    val available=remember{WebView.getCurrentWebViewPackage()!=null}
    val activity=androidx.activity.compose.LocalActivity.current
    val fill=activity?.getSystemService(AutofillManager::class.java)
    var browser by remember{mutableStateOf<WebView?>(null)}
    val school=u.app.academic.school
    DisposableEffect(r.uid){
        school.interactive=true
        onDispose {
            school.interactive=false
            if(!finished && activity?.isChangingConfigurations!=true)u.app.scope.launch{runCatching{u.app.academic.clearBrowser()}}
        }
    }
    fun complete(){
        if(finished || u.page.uid!=r.uid || !u.unlocked)return
        finished=true
        runCatching{fill?.commit()}
        u.back()
        u.work("正在核对教务账号"){
            val result=u.app.academic.refresh(login=true,continued=continued)
            val state=u.app.academic.state.value
            if(r.id=="portal" && state.linked && !state.expired && state.auto){
                u.repo.update{d->if(intranetPage.at(d).enabled)d else d.subscribe(listOf(intranetPage),true)}
            }
            u.toast(result)
        }
    }
    Column(Modifier.fillMaxSize().statusBarsPadding()){
        Top("学校统一身份认证",u::back)
        Row(Modifier.fillMaxWidth().padding(horizontal=16.dp),verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){
            Note(host,Modifier.weight(1f))
            if(available && host=="zhlgd.whut.edu.cn" && error.isEmpty())LinkButton("密码管理器"){
                val page=browser?:return@LinkButton
                if(!schoolAddress(page.url.orEmpty()) || page.url?.toUri()?.host!=host)return@LinkButton
                if(fill?.isEnabled==true){
                    runCatching {fill.requestAutofill(page)}
                    u.toast("点校方的账号或密码框，选择手机保存的登录信息")
                }else{
                    u.confirm("启用系统自动填充","请在手机设置中搜索「自动填充」，选择信任的密码管理器，再返回登录页。应用不会从网页读取密码。","打开设置"){
                        runCatching{activity?.startActivity(Intent(Settings.ACTION_SETTINGS))}
                            .onFailure{u.toast("请到手机设置中搜索自动填充")}
                    }
                }
            }
        }
        if(!available)Body("请先启用系统 WebView，再重新进入。",Modifier.padding(18.dp))
        else if(error.isNotEmpty()){
            Column(Modifier.padding(18.dp),verticalArrangement=gap){
                Body(error)
                Action("重新打开登录页"){error="";loading=true;generation++}
            }
        }else key(generation){
            if(loading)LinearProgressIndicator(Modifier.fillMaxWidth())
            if(!loading && host==OFFICE_HOST)LinkButton("已登录，核对本人教务账号"){complete()}
            AndroidView(modifier=Modifier.fillMaxWidth().weight(1f),factory={context->
                val resume=if(r.id=="verify" && generation==0)school.take(context) else null
                continued=resume!=null
                (resume?:WebView(context)).apply {
                    host=url?.toUri()?.host?:"zhlgd.whut.edu.cn"
                    settings.apply {
                        javaScriptEnabled=true
                        domStorageEnabled=true
                        allowFileAccess=false
                        allowContentAccess=false
                        mixedContentMode=WebSettings.MIXED_CONTENT_NEVER_ALLOW
                        cacheMode=WebSettings.LOAD_NO_CACHE
                    }
                    browser=this
                    importantForAutofill=View.IMPORTANT_FOR_AUTOFILL_YES
                    isSaveEnabled=false
                    CookieManager.getInstance().setAcceptThirdPartyCookies(this,false)
                    webViewClient=object:WebViewClient(){
                        override fun shouldOverrideUrlLoading(view:WebView,request:WebResourceRequest):Boolean {
                            return !schoolAddress(request.url.toString())
                        }
                        override fun shouldInterceptRequest(view:WebView,request:WebResourceRequest):WebResourceResponse? {
                            return if(schoolAddress(request.url.toString()))null
                            else WebResourceResponse("text/plain","UTF-8",null)
                        }
                        override fun onPageStarted(view:WebView,url:String,icon:android.graphics.Bitmap?){
                            if(!schoolAddress(url)){view.stopLoading();error="该页面超出校方登录范围，已停止。";return}
                            host=url.toUri().host.orEmpty()
                            loading=true
                        }
                        override fun onReceivedError(view:WebView,request:WebResourceRequest,e:WebResourceError){
                            if(request.isForMainFrame)error="校方页面暂时无法打开，请检查网络或连接校园网。"
                        }
                        override fun onReceivedHttpError(view:WebView,request:WebResourceRequest,response:WebResourceResponse){
                            if(request.isForMainFrame)error="校方暂未允许访问，请核对网络与登录权限。"
                        }
                        override fun onPageFinished(view:WebView,url:String){
                            loading=false
                            if(error.isEmpty() && schoolAddress(url,true) && schoolAddress(view.url.orEmpty(),true))complete()
                        }
                    }
                    if(resume==null)loadUrl(OFFICE_LOGIN)
                    else loading=false
                }
            },onRelease={view->
                if(browser===view)browser=null
                view.stopLoading()
                view.webViewClient=WebViewClient()
                view.clearHistory()
                view.clearCache(true)
                view.destroy()
            })
        }
    }
}
