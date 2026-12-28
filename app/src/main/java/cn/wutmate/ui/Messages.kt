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
import android.net.Uri
import androidx.core.net.toUri
import androidx.compose.foundation.text.selection.SelectionContainer
import cn.wutmate.io.Documents
import cn.wutmate.ai.Analyzer
import java.util.Locale

@Composable fun topicTint(t:Topic)=when(t){
    Topic.URGENT,Topic.EXAM->colors.error
    Topic.CHANGE,Topic.IMPORTANT->colors.tertiary
    Topic.EVENT,Topic.LIFE,Topic.INTEREST->colors.secondary
    Topic.OTHER,Topic.REVIEW->muted
    else->colors.primary
}
@Composable fun NoticeRow(u:Hub,n:Notice) {
    val f=n.info
    val tint=topicTint(f.topic)
    Column(Modifier.fillMaxWidth().clickable(role=Role.Button){u.message(n.id)}.padding(15.dp),verticalArrangement=Arrangement.spacedBy(7.dp)){
        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(7.dp)) {
            if(!n.read)Box(Modifier.size(7.dp).background(colors.primary,CircleShape).semantics {contentDescription="未读"})
            Pill(n.category,tint)
            Note(n.origins.firstOrNull()?.name.orEmpty(),Modifier.weight(1f))
            if(n.pinned)Glyph(R.drawable.ic_pin,16,colors.primary)
            if(!largeText)Note(if(n.origins.firstOrNull()?.dateOnly==true)dayTitle(today(n.at),u.day)else whenText(n.at,u.day))
        }
        Lead(f.headline)
        if(largeText)Note(if(n.origins.firstOrNull()?.dateOnly==true)dayTitle(today(n.at),u.day)else whenText(n.at,u.day))
        val meta=buildList {
            if(n.reviewPending && f.topic!=Topic.REVIEW)add("待确认")
            if(n.reviewedAt>0 && f.topic!=Topic.REVIEW)add("已核对")
            if(f.deadline>0)add(whenText(f.deadline))
            if(n.origins.size>1)add("${n.origins.size} 个来源")
            if(n.linkedId.isNotBlank())add("关联通知")
            if(n.scheduleHandled)add("课表已更新")
        }
        if(meta.isNotEmpty())Note(meta.joinToString(" · "),color=tint)
    }
}
@Composable fun Inbox(u:Hub) {
    val d=u.d
    var filter by rememberSaveable{mutableIntStateOf(0)}
    var text by rememberSaveable{mutableStateOf("")}
    var search by rememberSaveable{mutableStateOf(false)}
    var topic by rememberSaveable{mutableIntStateOf(-1)}
    var hit by remember {mutableStateOf<Set<String>>(emptySet())}
    LaunchedEffect(text,d.messages){
        if(text.isBlank())hit=emptySet() else {delay(180);hit=runCatching {u.repo.search(text)}.getOrDefault(emptySet())}
    }
    val rows=remember(d.messages,filter,text,topic,hit) {
        val q=text.trim()
        d.messages.asSequence().filter { n->
            (n.archived==(filter==5)) && (topic<0||n.info.topic.ordinal==topic && (topic!=Topic.REVIEW.ordinal || n.reviewPending)) &&
            (q.isEmpty() || ((n.id in hit || n.text.length>12000 || q.none { it.isLetterOrDigit() }) && (n.text.contains(q,true)||n.origins.any{it.name.contains(q,true)}))) &&
            when(filter){1->!n.read;2->n.info.important;3->n.info.related==true;4->n.reviewPending;else->true}
        }.sortedWith(compareByDescending<Notice>{it.pinned}.thenByDescending{it.received}).toList()
    }
    PageList("消息",actions={
        IconTap(R.drawable.ic_search,"搜索消息"){search=!search;text="";topic=-1}
        IconTap(R.drawable.ic_radio,"管理来源"){u.open(Dest.SOURCES)}
        IconTap(R.drawable.ic_plus,"导入消息",colors.primary){u.open(Dest.ADD_NOTICE)}
    }) {
        item {FilterBar(listOf("全部","未读","重要","与我有关","待确认","归档"),filter){filter=it}}
        if(search)item{
            Column(verticalArrangement=gap) {
                Field("搜索原文或来源",text,max=80){text=it}
                Wrap {
                    Choice("全部分类",topic<0){topic=-1}
                    Topic.entries.forEach{t->Choice(t.label,t.ordinal==topic){topic=t.ordinal}}
                }
            }
        }
        if(!search && filter==0 && topic<0)item {
            val sources=remember(d.feeds){d.webFeeds()}
            Sheet(pad=0){
                MenuItem(R.drawable.ic_globe,if(sources.isEmpty())"自动收取学校信息" else "学校网站与平台",sources.syncSummary(),colors.secondary){u.open(Dest.FEEDS)}
            }
        }
        if(rows.isEmpty()) item {
            Sheet {
                Blank(R.drawable.ic_inbox,if(d.messages.isEmpty())"还没有收到校园消息" else "这里暂无消息",
                    if(d.messages.isEmpty())"分享一条通知到理小伴，或粘贴群公告。原文会保存在本机。" else "检查筛选条件，或导入新的消息。",
                    "导入消息"){u.open(Dest.ADD_NOTICE)}
                Action("选择消息来源",R.drawable.ic_radio,Modifier.fillMaxWidth(),secondary=true){u.open(Dest.SOURCES)}
            }
        } else {
            item {Row(verticalAlignment=Alignment.CenterVertically){
                Note("${rows.size} 条消息",Modifier.weight(1f))
                if(rows.any{!it.read})LinkButton("本页标为已读"){
                    val ids=rows.mapTo(hashSetOf()) {it.id}
                    u.confirm("批量标为已读","将当前筛选出的 ${rows.count{!it.read}} 条未读消息标记为已读。","标记"){
                        u.change {it.copy(messages=it.messages.map{n->if(n.id in ids)n.copy(read=true)else n})}
                    }
                }
            }}
            items(rows,key={it.id}){n->Sheet(pad=0){NoticeRow(u,n)}}
        }
    }
}
@Composable fun AddNotice(u:Hub,r:Route) {
    val context=LocalContext.current
    var raw by rememberSaveable{mutableStateOf(r.text)}
    var source by rememberSaveable{mutableStateOf(if(r.text.isEmpty())"手动导入"else "主动分享")}
    var at by rememberSaveable{mutableLongStateOf(now())}
    var loaded by rememberSaveable {mutableStateOf(false)}
    var warning by rememberSaveable{mutableStateOf("")}
    var custom by rememberSaveable{mutableStateOf(false)}
    fun read(uri:Uri) {
        u.work("正在本机读取，图片和文档不会上传"){
            val result=Documents.read(context,uri)
            raw=result.text
            source=result.label
            warning=result.warning
        }
    }
    val doc=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){it?.let{read(it)}}
    LaunchedEffect(r.uid){if(!loaded && r.file!=null){loaded=true;read(r.file)}}
    val f=remember(raw,at){ if(raw.isNotBlank())u.d.analyze(raw,at)else null }
    fun submit(){
        if(raw.isBlank()){u.toast("请先输入或选择消息");return}
        val key=noticeKey(raw,at)
        u.work("正在整理消息"){
            val result=u.repo.update { it.ingest(raw,source,at) }
            val n=result.messages.first{it.key==key}
            u.back()
            u.message(n.id)
            u.toast(if(n.origins.size>1)"已合并重复消息"else "消息已保存")
        }
    }
    Form("导入消息",u::back){
        FormBlock("消息原文"){
            Field("来源",source,max=120){source=it}
            Field("粘贴或输入原文",raw,lines=6,max=30000,hint="保留原始措辞以便核对，最多三万字。"){raw=it}
            if(warning.isNotBlank())Note(warning,color=colors.tertiary)
            Wrap {
                Action("图片识别",R.drawable.ic_scan_text,secondary=true){doc.openSystem(context,arrayOf("image/*"))}
                Action("文件导入",R.drawable.ic_file_up,secondary=true){doc.openSystem(context,Documents.mime)}
            }
            Toggle("指定原始发布时间",custom,"默认按导入时间解析“明天”等相对日期。"){custom=it;if(!it)at=now()}
            if(custom){
                CalendarButton("发布时间",today(at)){at=time(it,minute(at))}
                TimeButton("发布时间",minute(at)){at=time(today(at),it)}
            }
        }
        if(f!=null)FormBlock("本机分析预览"){
            Wrap { Pill(f.topic.label,topicTint(f.topic));if(f.review && f.topic!=Topic.REVIEW)Pill("待确认",colors.tertiary) }
            Body(f.summary)
            Note(f.reason)
            if(f.deadline>0)Lead("时间  ${timestamp(f.deadline)}")
            else if(f.timeEvidence.isNotEmpty()) Note("时间待确认  ${f.timeEvidence}")
            if(f.action && !f.review && f.deadline>now() && u.d.capture.automaticTodo)Note("符合条件时将关联或创建一项待办。")
        }
        Action("保存并查看",R.drawable.ic_check,Modifier.fillMaxWidth(),enabled=raw.isNotBlank(),click=::submit)
    }
}
@Composable fun NoticeDetail(u:Hub,r:Route) {
    val d=u.d
    val n=d.messages.find{it.id==r.id}
    if(n==null){Gone(u,"此消息已被清理");return}
    val context=LocalContext.current
    val f=n.info
    val parent=d.messages.find{it.id==n.linkedId}
    val task=d.todos.find{n.id in it.sources || (n.linkedId.isNotEmpty() && n.linkedId in it.sources)}
    var keyword by rememberSaveable{mutableStateOf(f.course)}
    var note by rememberSaveable{mutableStateOf("")}
    val label=d.labels.firstOrNull{it.id==n.id}
    LaunchedEffect(r.id) { if(!n.read)u.repo.update{it.copy(messages=it.messages.map{m->if(m.id==n.id)m.copy(read=true)else m})} }
    fun update(transform:(Notice)->Notice) {
        u.change { s->s.copy(messages=s.messages.map{v->if(v.id==n.id)transform(v)else v}) }
    }
    Form("消息详情",u::back,actions={
        IconTap(if(n.pinned)R.drawable.ic_pin_off else R.drawable.ic_pin,if(n.pinned)"取消置顶"else "置顶"){update{it.copy(pinned=!it.pinned)}}
        IconTap(R.drawable.ic_bell,"单独设置提醒"){u.open(Dest.ALERT,"n:"+n.id)}
    }){
        FormBlock {
            Wrap {
                Pill(n.category,topicTint(f.topic))
                if(n.reviewPending && f.topic!=Topic.REVIEW)Pill("待人工确认",colors.tertiary)
                if(n.reviewedAt>0 && f.topic!=Topic.REVIEW)Pill("已核对",colors.primary)
                if(f.correction.isNotBlank())Pill(f.correction,colors.error)
            }
            Title(f.headline)
            Note("${n.origins.firstOrNull()?.name} · ${n.origins.firstOrNull()?.stamp()?:timestamp(n.at)}")
            if(f.summary.trimEnd('。','！','!','.')!=f.headline.trimEnd('。','！','!','.'))Body(f.summary)
            listOf("适用年级" to f.grade,"专业" to f.major,"班级" to f.group,"校区" to f.campus,"课程" to f.course,
                "时间" to if(f.deadline>0)timestamp(f.deadline)else if(f.timeEvidence.isNotBlank())"待确认（${f.timeEvidence}）" else "",
                "地点" to f.location,"提交平台" to f.platform,
                "参加要求" to when(f.mandatory){true->"原文有明确要求";false->"自愿或非强制";null->""}
            ).filter{it.second.isNotBlank()}.forEach{(label,value)->Body("$label  $value")}
            Note("相关性  "+when(f.related){true->"与我有关";false->"可能不适用";null->"待确认"}+" · 紧急程度  "+listOf("低","一般","重要","紧急")[f.urgency.coerceIn(0,3)])
            Note("${f.engine} · 置信度 ${f.confidence}%\n${f.reason}")
            if(f.location.isBlank()&&f.topic in setOf(Topic.EXAM,Topic.CHANGE,Topic.EVENT))Note("地点未确定，请查阅原文。")
            if(note.isNotEmpty())Body(note,color=colors.tertiary)
            LinkButton("使用所选模型复核"){
                u.work("正在核对原文") { note=Analyzer.run(u.app,n.id,false) }
            }
        }
        if(parent!=null)Sheet(pad=0) { MenuItem(R.drawable.ic_link,"关联的早期消息",parent.info.headline){u.message(parent.id)} }
        d.messages.filter { it.linkedId==n.id }.forEach { subsequent->
            Sheet(pad=0){ MenuItem(R.drawable.ic_history,"后续通知",subsequent.info.headline,colors.tertiary){u.message(subsequent.id)} }
        }
        if(f.change.isNotBlank())FormBlock("课表修改建议"){
            Body("原文提到${f.change}。"+if(n.scheduleHandled)"已处理，可在记录中撤销。"else "请先核对日期、课程和教室。")
            if(!n.scheduleHandled)Note(n.proposal().description(f.change),color=colors.onPrimaryContainer)
            if(n.scheduleHandled)LinkButton("查看记录"){u.open(Dest.HISTORY)}
            else Action("核对并调整课表",R.drawable.ic_calendar_clock){
                val c=d.courseFor(f.course)
                u.open(Dest.ADJUST,c?.id.orEmpty(),n.proposal().oldDay.takeIf{it>0}?:u.day,n.id)
            }
        }
        if(f.topic==Topic.EXAM && n.scheduleHandled)LinkButton("查看考试修改记录"){u.open(Dest.HISTORY)}
        if(f.topic==Topic.EXAM && !n.scheduleHandled) {
            Action("核对后添加考试",R.drawable.ic_graduation_cap,Modifier.fillMaxWidth(),secondary=true){
                val proposal=n.proposal()
                val start=proposal.start?:480
                u.push(Route(Dest.COURSE,course=Course(name=f.course,place=proposal.place,campus=proposal.campus,exam=true,
                    onDay=proposal.newDay.takeIf{it>0}?:u.day,start=start,end=proposal.end?:minOf(start+90,1439),sourceId=n.id,color=2)))
            }
        }
        if(task!=null) {
            Sheet(pad=0){MenuItem(R.drawable.ic_list_todo,"关联待办",task.title){u.viewTodo(task.id)}}
            if(!task.done && f.deadline>0 && f.deadline!=task.due && f.correction!="取消" && !risky(n.text)) {
                Action("核对新的截止时间",modifier=Modifier.fillMaxWidth()){
                    u.confirm("更新截止时间","原来  ${timestamp(task.due)}\n更新为  ${timestamp(f.deadline)}\n将重新计算提醒。","确认更新"){
                        u.change("已更新截止时间"){s->
                            val current=s.todos.find{it.id==task.id}
                            require(current==task){"待办已有变动，请重新核对"}
                            s.todo(task.copy(due=f.deadline,updated=now(),sources=(task.sources+n.id).distinct(),
                                history=(task.history+"${timestamp(now())} 人工确认后续通知").takeLast(80)))
                        }
                    }
                }
            }
        } else if(!risky(n.text))Action("从原文创建待办",R.drawable.ic_notebook_pen,Modifier.fillMaxWidth(),secondary=true){
            u.newTodo(Todo(title=f.titleForTask(),sources=listOf(n.id),due=f.deadline,priority=if(f.important)2 else 1,courseId=d.courseFor(f.course)?.id.orEmpty()))
        }
        n.origins.forEachIndexed{index,origin->
            FormBlock("消息原文"+if(n.origins.size>1)" ${index+1}"else ""){
                Note("${origin.name} · ${origin.stamp()}")
                if(origin.excerpt) Note(when{
                    origin.quotedWeb()->"同步了正文摘录，不含图片和附件。重要事项请核对原文。"
                    origin.name=="掌上吾理"->"来自系统通知，请以掌上吾理的最新内容为准。"
                    else->"只同步了标题，请在原始平台查看正文和附件。"
                })
                SelectionContainer { Body(origin.body.ifEmpty{n.text}) }
                if(campusPortalArticle(origin.link) && !origin.quotedWeb())
                    Note("正文在综合信息网。订阅该入口后，连接校园网时会尝试补收近期摘录。")
                if(campusHttpArticle(origin.link))Note("学校提供的 HTTP 页面未加密，请核对来源，勿输入账号。",color=colors.tertiary)
                if(origin.link.startsWith("https://") || campusHttpArticle(origin.link))LinkButton("在浏览器查看原文"){
                    runCatching {context.startActivity(Intent(Intent.ACTION_VIEW,origin.link.toUri()))}.onFailure {u.toast("无法打开浏览器")}
                }
            }
        }
        if(f.review && !n.scheduleHandled)FormBlock("人工核对") {
            Note(if(n.reviewedAt>0)"已核对  "+timestamp(n.reviewedAt) else "查看原文后可以移出待确认列表。核对不会更改课表、待办或提醒。")
            Action(if(n.reviewPending)"标记已核对" else "移回待确认",modifier=Modifier.fillMaxWidth(),secondary=true){
                update { it.review(n.reviewPending) }
            }
        }
        FormBlock("帮助改进本机筛选") {
            if(label!=null)Note("已标注为"+if(label.expected)"重要"else "不重要")
            Field("同时记住关键词（可留空）",keyword,max=60){keyword=it}
            Wrap {
                listOf(true,false).forEach { value->
                    Choice(if(value)"重要"else "不重要",label?.expected==value){
                        u.change("已记录判断"){it.label(n,value,keyword)}
                    }
                }
            }
        }
        Wrap {
            Action(if(n.archived)"取消归档"else "归档",R.drawable.ic_archive,secondary=true){update{it.copy(archived=!it.archived)};u.back()}
            LinkButton("标为未读"){update{it.copy(read=false)};u.back()}
            LinkButton("删除消息",colors.error){
                u.confirm("移除原文和来源","已创建的任务会保留。","删除"){
                    u.save("消息已删除"){it.removeNotices(setOf(n.id))}
                }
            }
        }
    }
}
