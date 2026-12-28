package cn.wutmate.sources

import cn.wutmate.MateApp
import cn.wutmate.data.Vault
import cn.wutmate.domain.*
import kotlinx.coroutines.*
import java.net.InetSocketAddress
import java.net.Socket
import javax.net.ssl.*

/** The university guide recommends NetEase's certificate-matching TLS host. */
class CampusMail(private val app:MateApp):CampusSource {
    override val id=MAIL_ID
    override val coverage="仅最近三十天白名单发件人的邮件标题"
    override suspend fun fetch(previous:Feed):List<Incoming> = withContext(Dispatchers.IO) {
        val raw=Vault(app).read(MAIL_ID)
        require(raw.isNotEmpty()){"请先配置学校邮箱"}
        val config=codec.decodeFromString<MailAccess>(raw)
        config.validate()
        val ctx=currentCoroutineContext()
        withTimeoutOrNull(60_000) {
            coroutineScope {
                val plain=Socket()
                val closeOnCancel=launch(Dispatchers.IO,start=CoroutineStart.UNDISPATCHED) {
                    try {awaitCancellation()}finally {runCatching{plain.close()}}
                }
                try{
                    plain.soTimeout=16000
                    plain.connect(InetSocketAddress(MAIL_HOST,993),12000)
                    val factory=SSLSocketFactory.getDefault() as SSLSocketFactory
                    (factory.createSocket(plain,MAIL_HOST,993,true) as SSLSocket).use { tls->
                        tls.soTimeout=16000
                        tls.enabledProtocols=tls.supportedProtocols.filter{it=="TLSv1.2"||it=="TLSv1.3"}.toTypedArray()
                        tls.sslParameters=tls.sslParameters.apply{endpointIdentificationAlgorithm="HTTPS"}
                        tls.startHandshake()
                        if(!HttpsURLConnection.getDefaultHostnameVerifier().verify(MAIL_HOST,tls.session))
                            throw SSLPeerUnverifiedException("Invalid certificate")
                        require(app.store.load().mailFeed()==previous && Vault(app).read(MAIL_ID)==raw){"邮箱设置已更改"}
                        MailReader(tls.inputStream,tls.outputStream).read(config,now()){
                            ctx.ensureActive()
                            ensureActive()
                            require(app.store.state.value?.mailFeed()==previous){"邮箱已暂停同步"}
                        }
                    }
                }finally {
                    closeOnCancel.cancel()
                    runCatching{plain.close()}
                }
            }
        }?:throw java.net.SocketTimeoutException()
    }
}
