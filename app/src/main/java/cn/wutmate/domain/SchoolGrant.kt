package cn.wutmate.domain

import kotlinx.serialization.Serializable

internal const val AUTH_ORIGIN="https://zhlgd.whut.edu.cn"
internal const val GRANT_KEY="school-password|zhlgd.whut.edu.cn|jwxt.whut.edu.cn|v1"
internal const val CHALLENGE="校方要求本人验证，请继续登录"
internal const val INTERRUPTED="自动登录已暂停，请本人验证或重新设置密码"
internal const val REJECTED="校方未接受登录信息，已删除本机保存的密码"

// Deliberately not a data class. Neither logs nor the public state contain a credential.
@Serializable internal class SchoolGrant(val number:String,val password:String,val pending:Boolean=false){
    fun matches(s:AcademicSnapshot)=s.linked && s.owner==stableHash("office-user|"+number) &&
        number.matches(Regex("[a-zA-Z0-9_-]{3,40}")) && password.isNotBlank() && password.length<=128 &&
        password.none{it.isISOControl()}
    fun allowed(s:AcademicSnapshot)=!pending && matches(s) && s.canRecover()
    fun submitted()=SchoolGrant(number,password,true)
    fun verified()=SchoolGrant(number,password)
}

internal fun AcademicSnapshot.mayEnroll()=linked && recover &&
    (!expired || issue in setOf(LEGACY_EXPIRED,VERIFY_REQUIRED,INTERRUPTED,REJECTED,CHALLENGE))
internal fun isLoginForm(url:String?)=url==OFFICE_LOGIN
internal enum class SignInResult { SIGNED_IN, CHALLENGE_REQUIRED, REJECTED_PASSWORD, STOPPED, OFFLINE }
