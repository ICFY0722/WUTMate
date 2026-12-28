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
import cn.wutmate.MainActivity
import cn.wutmate.ai.ModelFiles
import cn.wutmate.data.Vault


@Composable fun Privacy(u:Hub) {
    val activity=androidx.activity.compose.LocalActivity.current as MainActivity
    val d=u.d
    var status by remember { mutableStateOf("") }
    var target by remember { mutableStateOf<Uri?>(null) }
    var restore by remember { mutableStateOf(false) }
    val out=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) {uri->
        restore=false;target=uri
    }
    val input=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->
        restore=true;target=uri
    }
    val cal=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/calendar")){uri->
        if(uri!=null)u.work("正在导出日历"){
            withContext(Dispatchers.IO){
                require(uri.scheme=="content")
                requireNotNull(activity.contentResolver.openOutputStream(uri,"wt")).use{stream->
                    stream.write(d.calendar().toByteArray())
                }
            }
            status="课表日历已导出"
            u.toast(status)
        }
    }
    fun setDays(n:Int) {
        val expired=d.messages.count{!it.pinned && n>0 && it.received<now()-n*DAY}
        val update={u.change("保留期限已更新"){s->s.copy(capture=s.capture.copy(retainDays=n)).prune()}}
        if(expired>0)u.confirm("缩短保留期限","将清理 $expired 条过期消息及其原文、关联标注和引用该消息的回答。已创建的待办和课程保留。","清理并保存",update)
        else update()
    }
    fun lock(v:Boolean){
        activity.authenticate(if(v)AuthGoal.ENABLE else AuthGoal.DISABLE)
    }
    GuardSecrets(u,target!=null)
    target?.let { uri->
        BackupPassword(restore,{target=null}){pass->
            target=null
            u.work(if(restore)"正在核对密码与备份"else "正在加密并导出"){
                try{
                    val value=withContext(Dispatchers.IO) {
                        require(uri.scheme=="content")
                        if(restore)requireNotNull(activity.contentResolver.openInputStream(uri)).use {Backups.read(it,pass)}
                        else {
                            requireNotNull(activity.contentResolver.openOutputStream(uri,"wt")).use {Backups.write(d,pass,it)}
                            null
                        }
                    }
                    if(value==null){status="已导出加密备份，请妥善保管文件和密码。";u.toast("备份完成")}
                    else {
                        val old=u.repo.load()
                        val counts="${value.courses.size} 条课程及考试、${value.todos.size} 项待办、${value.messages.size} 条消息"
                        u.confirm("用备份替换本机数据","导出时间  ${timestamp(value.exportedAt)}\n$counts\n将覆盖档案、日程、消息、提醒、对话、标注和记忆。当前附件关联会移除，来源和模型联网授权会关闭。本机应用锁、模型文件和费用记录保留。建议先备份当前数据。","确认覆盖"){
                            u.work("正在恢复数据"){
                                u.repo.update { current->
                                    value.restoreOn(current,old)
                                }
                                u.app.academic.clear()
                                u.app.notifier.sync()
                                status="恢复完成。请重新核对消息来源、附件与铃声。"
                                u.toast("已恢复，采集和联网模式已关闭")
                            }
                        }
                    }
                }catch(e:CancellationException){throw e}
                catch(e:Exception){
                    status=if(restore)"未恢复。请核对备份密码、文件和版本。" else "备份未成功，请检查存储权限、剩余空间和数据量。"
                    u.toast(status)
                }finally{pass.fill('\u0000')}
            }
        }
    }
    Form("隐私与数据",u::back) {
        FormBlock("本机保护"){
            Toggle("应用锁",d.options.lock,"离开应用后需要系统生物识别或锁屏凭据，隐藏小组件与通知内容，并限制截图。",change=::lock)
            Toggle("隐藏通知与组件详情",d.options.hideContent||d.options.lock,"仅在打开应用后查看具体内容。",enabled=!d.options.lock){v->
                u.change{it.copy(options=it.options.copy(hideContent=v))}
            }
            Toggle("外发前基础脱敏",d.ai.api.redaction,"替换邮箱、长数字、链接、凭据格式和部分档案字段。无法保证屏蔽所有隐私。"){v->
                val save={u.change{it.copy(ai=it.ai.copy(api=it.ai.api.copy(redaction=v)))}}
                if(!v)u.confirm("关闭脱敏","以后使用已授权接口时，可能发送可识别个人身份的文字。","关闭",save)else save()
            }
            Note("当前为${d.ai.mode.label}模式。通知读取还需来源设置和系统授权。")
            Wrap {
                LinkButton("管理消息来源"){u.open(Dest.SOURCES)}
                LinkButton("管理模型授权"){u.open(Dest.API)}
            }
        }
        FormBlock("备份与恢复"){
            Body("加密备份包括档案、课程、待办、提醒规则、消息原文、对话和记忆。使用独立的备份密码，忘记后无法找回。")
            Note("不含学校登录、教务查询缓存、密钥、邮箱授权、采集名单、模型、附件和本地铃声。备份内容上限 16 MB。")
            Action("创建加密备份",R.drawable.ic_file_lock_2,Modifier.fillMaxWidth()){
                out.openSystem(activity,"理小伴-${date(u.day)}.wmb")
            }
            Action("从备份恢复",R.drawable.ic_archive_restore,Modifier.fillMaxWidth(),secondary=true){input.openSystem(activity,arrayOf("*/*"))}
            if(d.courses.isNotEmpty())LinkButton("导出标准课表日历"){
                u.confirm("导出未加密的日历","包含课程和考试名称、时间、教师和地点。导入其他日历后，这些信息可能跟随该日历同步。","选择位置"){
                    cal.openSystem(activity,"理小伴-课表-${date(u.day)}.ics")
                }
            }
            if(status.isNotBlank())Body(status,color=colors.primary)
        }
        FormBlock("消息保留期限"){
            val days=listOf(7,30,90,180,365,0)
            Choices(days.map { if(it==0)"一直保留"else "$it 天" },days.indexOf(d.capture.retainDays)){setDays(days[it])}
            Note("按接收时间清理。已置顶的消息不参与自动清理。保留 ${d.messages.size} 条消息，其中 ${d.messages.count{it.pinned}} 条已置顶。")
        }
        FormBlock("清理本机数据"){
            LinkButton("清除历史消息",colors.error){
                u.confirm("清除所有消息","包括原文、置顶、归档、标注、观察统计和引用原文的对话。保留个人记忆、课表、待办和来源配置。此操作不可撤销。","确认清除"){
                    u.change("历史消息已清除"){it.prune(clear=true).copy(observations=emptyList())}
                }
            }
            LinkButton("清除对话记录",colors.error){u.confirm("清除对话","本机的 ${d.chat.size} 条对话记录将被永久删除。","清除"){
                u.change("对话已清除"){it.copy(chat=emptyList())}
            }}
            LinkButton("释放模型与下载缓存"){
                u.confirm("清理模型缓存","释放模型占用的运行内存，移除所有未完成的下载，保留已就绪的模型。","清理"){
                    u.work("正在释放模型"){ModelFiles.clearParts(u.app);u.toast("已清理模型缓存")}
                }
            }
            LinkButton("清除接口密钥、学校与邮箱授权",colors.error){
                u.confirm("移除本机授权","清除学校登录与教务缓存，切换纯本地模式，暂停邮箱同步并移除所有保存在本机的接口密钥和邮箱配置。服务商一侧的密钥需在其官网撤销。","移除"){
                    u.work("正在删除凭据"){
                        u.repo.update { s->s.copy(ai=s.ai.copy(mode=Mode.LOCAL,granted=emptySet(),autoAnalyze=false),
                            feeds=s.feeds.filterNot{it.id==MAIL_ID}) }
                        u.app.academic.clear()
                        withContext(Dispatchers.IO){Vault(u.app).eraseAll()}
                        u.toast("本机凭据已移除")
                    }
                }
            }
        }
    }
}

@Composable private fun BackupPassword(restore:Boolean,dismiss:()->Unit,go:(CharArray)->Unit) {
    var key by remember {mutableStateOf("")}
    var repeat by remember {mutableStateOf("")}
    var error by remember {mutableStateOf("")}
    AlertDialog(onDismissRequest=dismiss,properties=androidx.compose.ui.window.DialogProperties(
        securePolicy=androidx.compose.ui.window.SecureFlagPolicy.SecureOn),title={Lead(if(restore)"解密备份"else "设置备份密码")},text={
        Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=gap){
            Note(if(restore)"解密后还需核对并确认才会覆盖现有数据。"else "至少八个字符。请妥善保管，应用不会保存备份密码。")
            Field("备份密码",key,secret=true,max=200){key=it}
            if(!restore)Field("再次输入密码",repeat,secret=true,max=200){repeat=it}
            if(error.isNotBlank())Note(error,color=colors.error)
        }
    },dismissButton={LinkButton("取消",onClick=dismiss)},confirmButton={
        LinkButton(if(restore)"解密并预览"else "加密导出"){
            when{
                key.length<8||key.isBlank()->error="密码至少需要八个字符"
                !restore&&key!=repeat->error="两次输入的密码不一致"
                else->{val pass=key.toCharArray();key="";repeat="";go(pass)}
            }
        }
    })
}
