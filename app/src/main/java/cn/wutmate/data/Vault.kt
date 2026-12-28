package cn.wutmate.data

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import cn.wutmate.domain.stableHash
import java.security.KeyStore
import javax.crypto.*
import javax.crypto.spec.GCMParameterSpec

/** Credentials are local to this installation and bound to the configured service identity. */
class Vault(context:Context) {
    private val prefs=context.getSharedPreferences("secure.local",Context.MODE_PRIVATE)
    private fun key():SecretKey=synchronized(lock) {
        val ks=KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(alias,null) as? SecretKey)?:KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setRandomizedEncryptionRequired(true).build())
            generateKey()
        }
    }
    // A synchronous commit result is required here. KTX edit(commit = true) drops that result.
    @android.annotation.SuppressLint("UseKtx")
    private inline fun persist(write:SharedPreferences.Editor.()->Unit) {
        val editor=prefs.edit()
        editor.write()
        check(editor.commit()){"未能保存本机凭据"}
    }
    fun contains(service:String) = prefs.contains(stableHash(service))
    fun set(service:String,value:String) {
        if(value.isEmpty()){erase(service);return}
        val c=Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE,key())
        c.updateAAD(service.toByteArray())
        val sealed=c.iv+c.doFinal(value.toByteArray())
        persist { putString(stableHash(service),Base64.encodeToString(sealed,Base64.NO_WRAP)) }
    }
    fun read(service:String):String {
        val raw=prefs.getString(stableHash(service),null)?:return ""
        val sealed=Base64.decode(raw,Base64.NO_WRAP)
        val c=Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,sealed,0,12))
        c.updateAAD(service.toByteArray())
        return c.doFinal(sealed,12,sealed.size-12).toString(Charsets.UTF_8)
    }
    fun eraseAll()=persist { clear() }
    fun erase(service:String)=persist { remove(stableHash(service)) }
    companion object {private val lock=Any();private const val alias="cn.wutmate.private.v1"}
}
