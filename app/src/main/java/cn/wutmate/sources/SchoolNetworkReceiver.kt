package cn.wutmate.sources

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import cn.wutmate.mate
import kotlinx.coroutines.launch

// ConnectivityService keeps the explicit broadcast token when the process goes away.
// Never trust extras, bind the process to a network or start a sign-in activity here.
class SchoolNetworkReceiver:BroadcastReceiver(){
    override fun onReceive(context:Context,intent:Intent){
        if(intent.action!=AVAILABLE)return
        val done=goAsync()
        val app=context.mate
        app.scope.launch{
            try{app.academic.networkAvailable()}
            finally{done.finish()}
        }
    }

    internal companion object {
        private const val AVAILABLE="cn.wutmate.SCHOOL_NETWORK_AVAILABLE"
        private fun token(context:Context,flags:Int):PendingIntent?=PendingIntent.getBroadcast(
            context,7403,Intent(context,SchoolNetworkReceiver::class.java).setAction(AVAILABLE),
            PendingIntent.FLAG_IMMUTABLE or flags)

        fun registered(context:Context)=token(context,PendingIntent.FLAG_NO_CREATE)!=null

        fun request()=NetworkRequest.Builder()
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET)
            .addTransportType(NetworkCapabilities.TRANSPORT_VPN)
            .build()

        fun listen(context:Context,enabled:Boolean,renew:Boolean=false){
            val cm=context.getSystemService(ConnectivityManager::class.java)
            val existing=token(context,PendingIntent.FLAG_NO_CREATE)
            if(!enabled){
                if(existing!=null){
                    runCatching{cm.unregisterNetworkCallback(existing)}
                    existing.cancel()
                }
                return
            }
            // Re-registering for an already available network would replay its arrival
            // on every cold worker start. Reuse the token except after boot or update.
            if(existing!=null && !renew)return
            val operation=existing?:checkNotNull(token(context,0))
            try{cm.registerNetworkCallback(request(),operation)}
            catch(_:RuntimeException){operation.cancel()} // periodic work remains active
        }
    }
}
