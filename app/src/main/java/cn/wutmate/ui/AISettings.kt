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


import android.os.Build
import androidx.core.net.toUri
import android.content.Intent
import cn.wutmate.ai.*
import cn.wutmate.data.Vault
import java.util.Locale

@Composable fun Models(u:Hub) {
    val d=u.d
    val a=d.ai
    val files=a.models
    val installed=files.filter{it.status==READY}
    val downloads by ModelFiles.progress.collectAsState()
    val mem=remember(files,u.tick){u.app.ram()}
    var refresh by remember { mutableIntStateOf(0) }
    val storage by produceState<Result<Long>?>(null,files,downloads.isEmpty(),refresh){
        value=null
        value=try { Result.success(u.app.modelSpace()) }
        catch(c:CancellationException) {throw c}
        catch(e:Exception) {Result.failure(e)}
    }
    val space=storage?.getOrNull()
    val available=space?:0L
    val suggestion=when {
        mem.lowMemory || mem.totalMem<=catalog.first().size+600_000_000L || mem.availMem<=230_000_000L->null
        mem.totalMem>=8_000_000_000 && mem.availMem>=2_400_000_000 && available>2_800_000_000->catalog[2]
        mem.totalMem>=5_000_000_000 && mem.availMem>=1_300_000_000 && available>1_000_000_000->catalog[1]
        available>=catalog.first().size+MODEL_RESERVE->catalog.first()
        else ->null
    }
    var status by rememberSaveable { mutableStateOf("") }
    val picker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->
        if(uri!=null)u.work("导入并校验量化模型"){
            try{ModelFiles.import(u.app,uri);status="已导入并选中模型。可先进行性能测试。"}
            catch(e:Exception){status=safeError(e)}
        }
    }
    fun start(m:CatalogModel) {
        u.work { ModelFiles.enqueue(u.app,m) }
    }
    PageList("本地模型",u::back,actions={IconTap(R.drawable.ic_settings_2,"性能设置"){u.open(Dest.PERFORMANCE)}}){
        item {
            FormBlock("这台手机") {
                Body("运行内存 ${mem.totalMem.space()}，当前可用 ${mem.availMem.space()}\n存储可用 ${space?.space()?:if(storage==null)"正在检查"else "暂时无法读取"}")
                when {
                    suggestion!=null->Lead("建议先用 ${suggestion.name}",color=colors.primary)
                    storage==null->Note("正在核对模型所需空间")
                    space==null->LinkButton("重新检查可用存储"){refresh++}
                    available<catalog.first().size+MODEL_RESERVE->Note("可用空间偏少，下载新模型前请先清理存储。")
                    else->Note("当前可用内存偏少，建议暂时使用规则分析。")
                }
                Note("根据可用内存和存储估算。模型另行下载，未安装也能使用课表、规则分析与提醒。大模型更耗时，注意发热。")
                if(status.isNotEmpty()) Body(status)
                if(a.lastRun.isNotBlank() && !status.startsWith(a.lastRun))Note("最近一次 · ${a.lastRun}")
            }
        }
        item {
            FormBlock("本机文件"){
                if(installed.isEmpty())Note("没有可用的 GGUF 文件。支持中文对话模型，优先使用下方官方来源。")
                installed.forEach { m->
                    Lead(m.name)
                    Note("${m.size.space()} · "+if(m.id==a.active)"已选中"else m.status)
                    Wrap {
                        if(m.id!=a.active)Action("切换",secondary=true){u.work{ModelFiles.select(u.app,m.id);status="已切换"}}
                        else Action("测试推理",R.drawable.ic_gauge,secondary=true){
                            u.work("正在手机上实际运行模型"){
                                status=try {
                                    val result=Local.generate(u.app,RequestText("请简短用中文作答。","请用一句话向新同学问好。",Operation.CHAT,48))
                                    result.report()+"\n"+result.text.take(150)
                                }catch(e:Exception){safeError(e)}
                            }
                        }
                        LinkButton("删除",colors.error){
                            u.confirm("删除本地模型","将释放 ${m.size.space()}，不会删除你选择导入的原始文件。","删除"){
                                u.work("正在释放模型"){ ModelFiles.remove(u.app,m.id);status="模型已删除" }
                            }
                        }
                    }
                    Div()
                }
                Action("导入 GGUF 文件",R.drawable.ic_file_up,Modifier.fillMaxWidth(),secondary=true){
                    u.confirm("选择可信的量化模型","只导入你信任的模型文件。本应用将复制一份至私有目录，文件头校验无法保证第三方模型安全。","选择文件"){picker.openSystem(u.app,arrayOf("*/*"))}
                }
                Toggle("仅无线局域网下载",a.wifi){v->u.change{it.copy(ai=it.ai.copy(wifi=v))}}
                Toggle("自动复核复杂消息",a.autoAnalyze,"只处理新收到的长文本或待确认消息。混合模式下自动分析仅在本机进行。"){
                    v->if(v&&a.mode==Mode.REMOTE)u.confirm("授权后台分析","仅在你同时允许“消息分析”接入外部服务后，后台才会把相关消息发送到已配置接口。可能产生费用。","开启"){u.change {it.copy(ai=it.ai.copy(autoAnalyze=true))}}
                    else u.change{it.copy(ai=it.ai.copy(autoAnalyze=v))}
                }
            }
        }
        item { Heading("官方量化模型") }
        items(catalog,key={it.id}) { m->
            val file=files.find{it.id==m.id}?:installed.find{it.hash==m.sha}
            val bytes=if(file?.status=="下载中") downloads[m.id]?:file.bytes else file?.bytes?:0L
            val ready=file?.status==READY
            val ongoing=file!=null && file.downloading()
            Sheet {
                Lead(m.name)
                Note("${m.size.space()} · ${file?.status?:"未下载"}")
                if(file!=null && !ready){
                    Spacer(Modifier.height(12.dp))
                    LinearProgressIndicator(progress={ (bytes.toFloat()/m.size).coerceIn(0f,1f)},modifier=Modifier.fillMaxWidth())
                    Note("${bytes.space()} / ${m.size.space()}")
                }
                Wrap{
                    if(ongoing)LinkButton("暂停"){u.work{ModelFiles.pause(u.app,file)}}
                    else if(!ready) LinkButton(if(file==null)"下载"else "继续下载"){
                        if(file==null)u.confirm("下载 ${m.name}","从千问官方仓库下载 ${m.size.space()}，将核对文件大小和 SHA-256。网络不可用时可在电脑下载后导入。","下载"){start(m)}
                        else start(m)
                    }
                    if(file!=null&&!ready)LinkButton("移除缓存",colors.error){u.confirm("删除未完成下载","下次需要重新下载。","删除"){u.work{ModelFiles.remove(u.app,m.id,onlyIncomplete=true)}}}
                    LinkButton("模型说明"){
                        runCatching{u.app.startActivity(Intent(Intent.ACTION_VIEW,"https://huggingface.co/Qwen/${m.repo}".toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))}.onFailure{u.toast("请安装浏览器")}
                    }
                }
            }
        }
        item { Sheet(pad=0){MenuItem(R.drawable.ic_server,"接口模式与预算",a.mode.label){u.open(Dest.API)}} }
    }
}

@Composable fun ApiScreen(u:Hub) {
    val app=u.app;val d=u.d;val active=d.ai
    val vault=remember{Vault(app)}
    var api by saved(active.api)
    var mode by rememberSaveable { mutableStateOf(active.mode) }
    var grants by remember { mutableStateOf(active.granted) }
    // Never store the secret in saved state or activity arguments.
    var secret by remember { mutableStateOf("") }
    var models by remember { mutableStateOf(emptyList<String>()) }
    var result by remember { mutableStateOf("") }
    var timeout by rememberSaveable {mutableStateOf(api.timeout.toString())}
    var retry by rememberSaveable {mutableStateOf(api.retry.toString())}
    var inPrice by rememberSaveable{mutableStateOf(api.inPrice.toString())}
    var outPrice by rememberSaveable{mutableStateOf(api.outPrice.toString())}
    var day by rememberSaveable{mutableStateOf(api.dayBudget.toString())}
    var month by rememberSaveable{mutableStateOf(api.monthBudget.toString())}
    val id=runCatching {api.keyId()}.getOrNull()
    val hasKey=if(id!=null)vault.contains(id)else false
    val lan=api.provider==OLLAMA
    GuardSecrets(u,secret.isNotBlank()||hasKey)
    val permission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){ok->result=if(ok)"局域网权限已授予"else "未获局域网权限，请在系统设置中允许"}
    fun values():Api = api.copy(url=api.url.trim().trimEnd('/'),model=api.model.trim(),fallback=api.fallback.trim(),timeout=timeout.toIntOrNull()?:-1,
        retry=retry.toIntOrNull()?:-1,inPrice=inPrice.toDoubleOrNull()?:-1.0,outPrice=outPrice.toDoubleOrNull()?:-1.0,
        dayBudget=day.toDoubleOrNull()?:-1.0,monthBudget=month.toDoubleOrNull()?:-1.0)
    fun test(fetch:Boolean) {
        val v=values()
        val target=runCatching{ v.endpoint() }.getOrElse{u.toast("请核对接口地址");return}
        u.confirm("连接所填接口","只向 $target 请求模型列表"+(if(lan)"。"else "，将使用此地址的认证信息。")+"不发送校园数据或生成请求。","连接") {
            u.work("正在读取模型列表"){
                result=try{
                    val list=ApiEngine.models(app,v,if(lan)""else secret.trim().ifEmpty {withContext(Dispatchers.IO){vault.read(v.keyId())}})
                    if(fetch)models=list
                    "连接成功，接口返回 ${list.size} 个模型。"
                }catch(e:Exception){safeError(e)}
            }
        }
    }
    fun save(){
        val v=values()
        if(mode==Mode.LOCAL) {
            u.save("已切换纯本地模式"){s->s.copy(ai=s.ai.copy(mode=Mode.LOCAL,granted=emptySet()))}
            return
        }
        val keyId=runCatching{v.keyId()}.getOrNull()
        val err=when{
            keyId==null->"请检查接口地址。外网必须使用 HTTPS，局域网仅接受私有数字地址。"
            v.model.isBlank()->"请填写主模型"
            grants.isEmpty()->"请选择允许联网的任务"
            !v.validPrices()->"超时 5 到 180 秒、重试 0 到 3 次，价格和预算须为非负数。"
            !lan && v.provider!=COMPATIBLE && !hasKey && secret.isBlank()->"当前地址尚未配置密钥"
            !lan && !v.free && listOf(v.inPrice,v.outPrice,v.dayBudget,v.monthBudget).any{it<=0}->"请填写实际单价和正数预算，未填写时禁止调用"
            else->""
        }
        if(err.isNotEmpty()){u.toast(err);result=err;return}
        u.confirm("允许指定任务连接接口","${v.provider} · ${v.url}\n任务  ${grants.joinToString("、"){it.label}}\n"+
            (if(mode==Mode.MIXED)"后台分析仍然在本机进行。手动对话或计划可能发送相关日程和问题。" else "允许的任务将把所需问题或消息内容发到此接口，自动分析可在后台运行。")+
            (if(lan)"局域网明文仅限可信网络。"else "可能产生费用。预算按配置估算，实际账单以服务商为准。"),"授权保存") {
            u.work("正在保存"){
                if(!lan&&secret.isNotBlank())withContext(Dispatchers.IO){vault.set(v.keyId(),secret.trim())}
                secret=""
                u.repo.update {s->s.copy(ai=s.ai.copy(mode=mode,api=v,granted=grants))}
                u.toast("配置已保存");u.back()
            }
        }
    }
    Form("模型接口与预算",u::back,actions={LinkButton("保存",onClick=::save)}) {
        FormBlock("运行模式"){
            Choices(Mode.entries.map{it.label},mode.ordinal){mode=Mode.entries[it]; if(mode==Mode.MIXED)grants=grants-Operation.EXTRACT}
            Body(when(mode){
                Mode.LOCAL->"所有日程和消息留在本机。日常规则无需下载模型。"
                Mode.MIXED->"分类、提取和后台复核留在本机。仅明确选择的对话、简报或复习计划使用接口。"
                Mode.REMOTE->"只有明确选中的任务可以请求接口。已授权的自动消息分析可能在后台发送内容。"
            })
            if(mode!=Mode.LOCAL){
                Operation.entries.filter{mode==Mode.REMOTE||it!=Operation.EXTRACT}.forEach{op->
                    Toggle(op.label,op in grants){v->grants=if(v)grants+op else grants-op}
                }
                Toggle("发送前基础脱敏",api.redaction,"替换已知档案字段、邮箱、号码和链接。脱敏无法识别所有个人信息。"){api=api.copy(redaction=it)}
            }
        }
        if(mode!=Mode.LOCAL){
            FormBlock("服务商与连接"){
                Choices(providers.keys.toList(),providers.keys.indexOf(api.provider)){idx->
                    val provider=providers.keys.elementAt(idx)
                    api=Api(provider,providers.getValue(provider))
                    secret="";models=emptyList();result="";grants=emptySet()
                    inPrice="0";outPrice="0";day="0";month="0"
                }
                Field("接口根地址",api.url,hint=if(lan)"如 http://192.168.1.10:11434/v1，电脑须运行 Ollama。" else "填写兼容接口根地址，不要包含密钥或查询参数。"){api=api.copy(url=it,free=false);secret="";models=emptyList();grants=emptySet();result=""}
                if(lan){
                    Note("HTTP 仅适用于可信局域网，不会发送接口密钥。建议使用受保护的网络。")
                    if(Build.VERSION.SDK_INT>=37 && !app.lanGranted())Action("授权本地网络",secondary=true){permission.openSystem(u.app,"android.permission.ACCESS_LOCAL_NETWORK")}
                }else{
                    Field("接口密钥",secret,secret=true,hint=if(hasKey)"当前地址已加密保存。留空可继续使用。"else "仅保存至本机密钥库保护的存储。",max=2000){secret=it}
                    if(hasKey&&id!=null)LinkButton("删除此地址的密钥",colors.error){u.confirm("删除密钥","删除后需要重新填写才能连接。","删除"){
                        u.work("正在删除密钥"){withContext(Dispatchers.IO){vault.erase(id)};secret="";result="密钥已移除"}
                    }}
                }
                Row(horizontalArrangement=gap){
                    Field("超时（秒）",timeout,Modifier.weight(1f),number=true,max=3){timeout=it}
                    Field("重试次数",retry,Modifier.weight(1f),number=true,max=1){retry=it}
                }
                Wrap { Action("测试连接",secondary=true){test(false)};Action("获取模型列表",secondary=true){test(true)} }
                if(result.isNotEmpty())Body(result)
                if(models.isNotEmpty()){
                    var filter by rememberSaveable{mutableStateOf("")}
                    Field("筛选模型",filter){filter=it}
                    val matches=models.filter{it.contains(filter,true)}
                    Note("匹配 ${matches.size} 项，显示前 25 项。选择将设为主模型。")
                    Wrap { matches.take(25).forEach{n->Choice(n,n==api.model){api=api.copy(model=n)}} }
                }
                Field("主模型名称",api.model,max=140){api=api.copy(model=it)}
                Field("备用模型（可选）",api.fallback,max=140){api=api.copy(fallback=it)}
            }
            if(!lan)FormBlock("价格与调用上限"){
                Toggle("确认这是免费接口",api.free,"仅当服务商确认免费时开启，开启后按零费用计算。"){api=api.copy(free=it)}
                if(!api.free){
                    Note("输入与输出单价分别按每百万词元的人民币金额填写。使用备用模型时请填写两者较高单价。")
                    Field("输入单价（元）",inPrice,number=true){inPrice=it}
                    Field("输出单价（元）",outPrice,number=true){outPrice=it}
                    Field("每日预算（元）",day,number=true){day=it}
                    Field("每月预算（元）",month,number=true){month=it}
                    Note("请求前先按文本大小和输出上限预留费用，再据响应修正。超时或用量缺失时保留估算值。")
                }
            }
        }
        FormBlock("本机用量"){
            val stats=d.stat()
            Body("今日 ${stats.calls} 次 · ${stats.tokens} 个词元（估算 ${stats.estimated} 个）")
            Note("今日 ¥%.5f · 本月 ¥%.5f".format(Locale.ROOT,stats.cost,d.monthSpend()))
            if(mode==Mode.LOCAL&&active.api.url.isNotBlank()&&runCatching{vault.contains(active.api.keyId())}.getOrDefault(false))
                LinkButton("清除已保存的当前密钥",colors.error){u.confirm("清除密钥","之后使用接口需要重新配置。","清除"){u.work("正在删除密钥"){withContext(Dispatchers.IO){vault.erase(active.api.keyId())};result="密钥已移除";u.toast("已清除")}}}
        }
        Action("保存配置",R.drawable.ic_check,Modifier.fillMaxWidth(),click=::save)
    }
}
