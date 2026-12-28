package cn.wutmate.domain

import java.net.URI

const val OLLAMA="局域网 Ollama"
const val COMPATIBLE="自定义兼容接口"
val providers=linkedMapOf(
    "DeepSeek" to "https://api.deepseek.com/v1",
    "OpenAI" to "https://api.openai.com/v1",
    "Gemini" to "https://generativelanguage.googleapis.com/v1beta/openai",
    "通义千问" to "https://dashscope.aliyuncs.com/compatible-mode/v1",
    COMPATIBLE to "https://",
    OLLAMA to "http://"
)
fun privateIpv4(host:String):Boolean {
    val octets=host.split(".")
    if(octets.size!=4 || octets.any{it.isBlank()|| it.length>3 || it.toIntOrNull() !in 0..255 || it.toInt().toString()!=it})return false
    val a=octets[0].toInt();val b=octets[1].toInt()
    return a==10 || a==192 && b==168 || a==172 && b in 16..31 || a==127
}
fun Api.endpoint():String {
    val u=runCatching {URI(url.trim().trimEnd('/'))}.getOrNull()?:throw IllegalArgumentException("请核对接口地址")
    val host=u.host?:throw IllegalArgumentException("请填写完整的接口地址")
    require(u.userInfo==null && u.rawQuery==null && u.fragment==null && u.rawPath.matches(Regex("""[/\w.-]*""")) &&
        ".." !in u.rawPath && (u.port==-1 || u.port in 1..65535)){"地址不能包含账号、查询参数或密钥"}
    if(provider==OLLAMA){
        require(privateIpv4(host) && u.scheme in listOf("http","https")){"局域网模式请填写私有网络数字地址"}
    } else require(u.scheme=="https" && !privateIpv4(host) && host!="localhost"){"外部服务必须使用安全连接"}
    val value=u.toASCIIString()
    return if(provider==OLLAMA && !value.endsWith("/v1"))"$value/v1" else value
}
fun Api.keyId()="api:$provider:"+endpoint()
fun Api.validPrices()=listOf(inPrice,outPrice,dayBudget,monthBudget).all{it.isFinite()&&it>=0} && timeout in 5..180 && retry in 0..3
fun Api.cost(input:Long,output:Long)=if(provider==OLLAMA||free)0.0 else (input*inPrice+output*outPrice)/1_000_000.0
fun Data.monthSpend(day:Long=today()):Double {
    val m=date(day)
    return stats.filter { date(it.day).let{d->d.year==m.year&&d.month==m.month} }.sumOf { it.cost }
}
fun Data.allowed(api:Api,inputLimit:Long,outputLimit:Long,day:Long=today()):Boolean {
    if(!api.validPrices())return false
    if(api.provider==OLLAMA||api.free)return true
    if(api.inPrice<=0.0||api.outPrice<=0.0||api.dayBudget<=0.0||api.monthBudget<=0.0)return false
    val cap=api.cost(inputLimit,outputLimit)
    return stat(day).cost+cap<=api.dayBudget && monthSpend(day)+cap<=api.monthBudget
}
fun Intelligence.route(op:Operation,background:Boolean=false):Mode=when {
    mode==Mode.LOCAL ->Mode.LOCAL
    op !in granted -> if(mode==Mode.MIXED)Mode.LOCAL else throw IllegalArgumentException("此任务未授权接口访问")
    mode==Mode.MIXED && (background || op==Operation.EXTRACT) ->Mode.LOCAL
    else->Mode.REMOTE
}
