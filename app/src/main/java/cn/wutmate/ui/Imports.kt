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


import android.net.Uri
import androidx.core.net.toUri
import android.content.Intent
import cn.wutmate.io.Documents

internal class CourseImportDraft {
    val raw=mutableStateOf("")
    val warning=mutableStateOf("")
    val visual=mutableStateOf(false)
    val taken=mutableStateOf(false)
    val rows=mutableStateOf(emptyList<Suggestion>())
    val edit=mutableStateOf("")
    val truncated=mutableStateOf(false)
    val showPreview=mutableStateOf(false)
}

@Composable fun ImportCourses(u:Hub,r:Route) {
    val context=LocalContext.current.applicationContext
    val d=u.d
    val draft=requireNotNull(r.importDraft)
    var raw by draft.raw
    var warning by draft.warning
    var visual by draft.visual
    var taken by draft.taken
    var rows by draft.rows
    var edit by draft.edit
    var truncated by draft.truncated
    val list=rememberLazyListState()
    val focus=LocalFocusManager.current
    var showPreview by draft.showPreview
    LaunchedEffect(showPreview) {
        if(showPreview && rows.isNotEmpty()) {
            focus.clearFocus()
            list.scrollToItem(if(d.term.monday==0L)2 else 1)
        }
        showPreview=false
    }
    fun read(file:Uri){
        u.work("在本机识别课表，长文档可能需要一点时间"){
            val read=Documents.read(context,file,timetable=true)
            visual=read.visual
            raw=read.text
            warning=read.warning
            rows=emptyList();edit=""
        }
    }
    val picker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){ it?.let{read(it)} }
    LaunchedEffect(r.uid){if(!taken && r.file!=null){taken=true;read(r.file)}}
    val valid=rows.filter { it.accepted }.mapNotNull{it.candidate(d.term)}
    fun commit(){
        if(valid.isEmpty()){u.toast("请先核对并勾选课程");return}
        val additions=mutableListOf<Course>()
        var collisions=0
        var probe=d
        for(c in valid) {
            if(probe.courses.any { it.sameMeeting(c) })continue
            if(probe.conflicts(c).isNotEmpty())collisions++
            additions+=c
            probe=probe.copy(courses=probe.courses+c)
        }
        if(additions.isEmpty()){u.toast("课程和现有记录重复");return}
        val summary="将加入 ${additions.size} 项，跳过 ${valid.size-additions.size} 项重复记录。"+
            (if(collisions>0)"其中 $collisions 项存在时间冲突。"else "")+
            "未选条目不会导入。可从修改记录整批撤销。"
        u.confirm("确认导入课表",summary,"导入"){
            u.save("已导入 ${additions.size} 项"){s->
                require(s.term==d.term && s.courses==d.courses){"课表已变化，请重新核对"}
                s.revise("导入 ${additions.size} 条日程",emptyList(),additions)
            }
        }
    }
    PageList("导入课表",u::back,state=list,actions={if(rows.isNotEmpty())LinkButton("导入 ${valid.size}",onClick=::commit)}) {
        if(d.term.monday==0L)item{Sheet(pad=0){ MenuItem(R.drawable.ic_calendar_range,"先设置学期首周","重复课程需要学期和节次，指定日期可单独导入。"){u.open(Dest.TERM)} }}
        item {
            FormBlock("选择课表"){
                AcademicMenu(u)
                Div()
                IwutMenu(u)
                Div()
                Wrap {
                    Action("课表截图",R.drawable.ic_scan_text){picker.openSystem(context,arrayOf("image/*"))}
                    Action("导入文件",R.drawable.ic_file_up,secondary=true){picker.openSystem(context,Documents.mime)}
                }
                Note("支持横向文字截图、PDF、Excel、制表符文本和 CSV。建议使用每行一门课的表格，列名包含课程名称、星期、周次、节次或开始和结束时间、教师、教室、校区。")
                LinkButton("打开学校学生服务页"){
                    runCatching {context.startActivity(Intent(Intent.ACTION_VIEW, "https://www.whut.edu.cn/ksfw/xs/".toUri()))}.onFailure{u.toast("没有可用的浏览器")}
                }
                Note("如果掌上吾理已同步课表，使用上方的自动读取即可。也可以导入学校允许导出的文件。")
                Field("粘贴课表或校正识别文字",raw,lines=5,max=30000){raw=it;rows=emptyList();edit=""}
                if(warning.isNotBlank())Note(warning,color=colors.tertiary)
                Action("生成校对清单",R.drawable.ic_list_checks,Modifier.fillMaxWidth(),enabled=raw.isNotBlank()){
                    u.work("解析课程"){
                        val input=raw
                        val manual=visual
                        val preview=withContext(Dispatchers.Default){TimetableImport.preview(input,d.term,manual)}
                        if(input==raw){
                            rows=preview.rows
                            truncated=preview.truncated
                            showPreview=rows.isNotEmpty()
                            edit=""
                        }
                        if(rows.isEmpty())u.toast("没有可解析的条目")
                    }
                }
            }
        }
        if(rows.isNotEmpty()) {
            item {
                Title("核对课程 · ${rows.size} 条")
                Note("可逐项编辑。图片、PDF 和不确定的结果需核对后勾选。每次最多预览 180 条。")
                if(truncated)Note("预览已达上限。其余课程未列出，请分批导入。",color=colors.error)
                Wrap {
                    LinkButton("取消全选"){rows=rows.map{it.copy(accepted=false)}}
                    LinkButton("清空预览"){rows=emptyList();edit=""}
                }
            }
            items(rows,key={it.id}){s->
                val course=s.candidate(d.term)
                val conflicts=course?.let{ c-> d.copy(courses=d.courses+valid.filterNot { it.id==c.id }).conflicts(c) }.orEmpty()
                fun update(v:Suggestion){ rows=rows.map{if(it.id==s.id)v else it} }
                Sheet {
                    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                        Checkbox(s.accepted&&course!=null,{update(s.copy(accepted=it))},enabled=course!=null)
                        Lead(s.name.ifBlank{"待核对"},Modifier.weight(1f))
                        IconTap(R.drawable.ic_square_pen,"校对此项"){edit=if(edit==s.id)""else s.id}
                    }
                    Note(s.raw)
                    if(s.caution.isNotBlank())Note(s.caution,color=colors.tertiary)
                    if(course==null)Note("待核对 · "+s.missing(d.term),color=colors.error)
                    else {
                        Body((if(course.onDay>0)date(course.onDay).toString()else "周${weekdayNames[course.weekday-1]}  第 ${course.weeks.ranges()} 周")+"  "+course.span,color=colors.primary)
                        Note(listOf(s.teacher,s.location,s.campus).joinToString("  "))
                        if(conflicts.isNotEmpty())Note(conflictText(conflicts),color=colors.error)
                    }
                    if(edit==s.id)Column(verticalArrangement=gap){
                        Field("课程名",s.name){update(s.copy(name=it))}
                        Field("教师",s.teacher){update(s.copy(teacher=it))}
                        Field("教室",s.location){update(s.copy(location=it))}
                        Field("校区",s.campus){update(s.copy(campus=it))}
                        Toggle("考试",s.exam){update(s.copy(exam=it))}
                        Field("指定日期，如 2026-09-01，重复课留空",s.dateText,max=10){update(s.copy(dateText=it))}
                        if(s.dateText.isBlank()){
                            Choices(weekdayNames.map{"周$it"},s.weekday-1){update(s.copy(weekday=it+1))}
                            Field("教学周次",s.weeks){update(s.copy(weeks=it))}
                            Choices(listOf("全周","单周","双周"),s.parity){update(s.copy(parity=it))}
                        }
                        Toggle("按节次",s.first>0){v->update(s.copy(first=if(v)1 else 0,last=if(v)1 else 0))}
                        if(s.first>0) {
                            Note("起始节次")
                            Choices(d.term.slots.indices.map{"${it+1}"},s.first-1){update(s.copy(first=it+1,last=maxOf(s.last,it+1)))}
                            Note("结束节次")
                            Choices(d.term.slots.indices.map{"${it+1}"},s.last-1){update(s.copy(last=it+1))}
                        } else Row(horizontalArrangement=gap){
                            Field("开始时刻",s.start,Modifier.weight(1f),hint="08:00",max=5){update(s.copy(start=it))}
                            Field("结束时刻",s.end,Modifier.weight(1f),hint="09:40",max=5){update(s.copy(end=it))}
                        }
                        Action("校对完成并勾选",enabled=course!=null){update(s.copy(accepted=true));edit=""}
                    }
                }
            }
            item {Action("确认导入 ${valid.size} 项",R.drawable.ic_check,Modifier.fillMaxWidth(),enabled=valid.isNotEmpty(),click=::commit)}
        }
    }
}
