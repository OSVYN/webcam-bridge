package com.wicam.app.net

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.util.Log

/**
 * Advertises the RTSP stream on the local network via mDNS / DNS-SD (Network
 * Service Discovery) so the Windows app can auto-discover the phone.
 *
 * Service type: `_wicam._tcp`. TXT attributes carry the stream path/token and a
 * human-readable device name so the desktop can build the full rtsp:// URL.
 */
class NsdAdvertiser(context: Context) {
    private val tag = "NsdAdvertiser"
    private val nsdManager = context.getSystemService(Context.NSD_SERVICE) as NsdManager
    private var listener: NsdManager.RegistrationListener? = null
    private var registered = false

    fun register(serviceName: String, port: Int, token: String?, deviceName: String) {
        if (registered) unregister()
        val serviceInfo = NsdServiceInfo().apply {
            this.serviceName = serviceName
            serviceType = SERVICE_TYPE
            this.port = port
            setAttribute("path", if (token != null) "/$token" else "/")
            setAttribute("name", deviceName)
            setAttribute("v", "1")
        }
        val l = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) {
                registered = true
                Log.i(tag, "registered mDNS service: ${info.serviceName}")
            }
            override fun onRegistrationFailed(info: NsdServiceInfo, errorCode: Int) {
                Log.w(tag, "mDNS registration failed: $errorCode")
            }
            override fun onServiceUnregistered(info: NsdServiceInfo) {
                registered = false
                Log.i(tag, "mDNS service unregistered")
            }
            override fun onUnregistrationFailed(info: NsdServiceInfo, errorCode: Int) {
                Log.w(tag, "mDNS unregistration failed: $errorCode")
            }
        }
        listener = l
        try {
            nsdManager.registerService(serviceInfo, NsdManager.PROTOCOL_DNS_SD, l)
        } catch (e: Exception) {
            Log.w(tag, "registerService error", e)
        }
    }

    fun unregister() {
        val l = listener ?: return
        try { nsdManager.unregisterService(l) } catch (_: Exception) {}
        listener = null
        registered = false
    }

    companion object {
        const val SERVICE_TYPE = "_wicam._tcp."
    }
}
