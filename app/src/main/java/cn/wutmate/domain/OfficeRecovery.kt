package cn.wutmate.domain

import kotlinx.coroutines.CancellationException
import java.io.IOException
import java.net.URI

// Passive CAS sign-in. No login forms or passwords, even when the school asks
// for interaction. Only the already configured undergraduate service may return.
internal const val PASSIVE_LOGIN=OFFICE_LOGIN+"&gateway=true"
internal const val LEGACY_EXPIRED="教务登录已失效或需要再次认证"
internal const val VERIFY_REQUIRED="统一认证需要本人确认，请打开校方登录页"
internal class GatewayStep(val code:Int,val destination:String?=null)
internal fun AcademicSnapshot.canRecover()=linked && recover && (!expired || issue==LEGACY_EXPIRED)
internal fun AcademicSnapshot.periodicAllowed()=linked && auto && (!expired || canRecover())

internal suspend fun passiveOfficeSession(request:suspend (String)->GatewayStep):Boolean {
    fun inspect(step:GatewayStep){
        if(step.code>=500 || step.code in setOf(408,429))throw IOException()
    }
    val first=request(PASSIVE_LOGIN)
    inspect(first)
    if(first.code !in setOf(302,303,307,308))return false
    val callback=first.destination?:return false
    if(callback.length>4096 || !schoolAddress(callback,true))return false
    val uri=URI(callback)
    if(uri.rawFragment!=null)return false
    val query=uri.rawQuery?.split('&')?:return false
    if(query.size!=2 || "forceCas=1" !in query ||
        query.none{it.matches(Regex("""ticket=[a-zA-Z0-9._~+-]{1,3072}"""))})return false
    val service=request(callback)
    inspect(service)
    // The service can issue its session and then redirect to a clean URL.
    // Never follow that redirect. Only a subsequent account check proves success.
    return service.code in 200..299 || service.code in setOf(302,303) &&
        service.destination?.let{it==OFFICE_HOME || it==OFFICE_HOME.substringBefore('?') ||
            it==URI(OFFICE_HOME).rawPath}==true
}

/** Single flight is provided by AcademicSync's lock. At most one passive attempt
 * and one authenticated retry, with identity verification around both reads. */
internal suspend fun AcademicSnapshot.readWithRecovery(
    slots:List<Period>, at:Long, interactive:Boolean, read:OfficeCall, restore:suspend ()->Boolean
):AcademicSnapshot {
    if(expired && !interactive && !canRecover())throw OfficeExpired()
    val first=try{readOffice(slots,at,read)}catch(_:OfficeExpired){null}
    if(first!=null && !first.partialAuth)return first
    if(interactive || !canRecover() || at-lastRecoveryAttempt in 0 until 5*MINUTE && lastRecoveryAttempt>0)
        return first?:throw OfficeExpired()
    val partial=first?.copy(lastRecoveryAttempt=at)
    try {
        if(!restore())return partial?:throw OfficeExpired()
        val second=(first?:this).readOffice(slots,at,read)
        return second.copy(lastRecoveryAttempt=at,lastRecovered=if(!second.partialAuth)at else lastRecovered)
    }catch(e:CancellationException){throw e}
    catch(e:OtherStudent){throw e}
    catch(e:OfficeExpired){throw e}
    catch(e:IOException){return partial?:throw e}
}
