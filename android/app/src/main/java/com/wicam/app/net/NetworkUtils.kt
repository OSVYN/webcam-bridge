package com.wicam.app.net

import java.net.Inet4Address
import java.net.NetworkInterface

/** Helpers for discovering the device's local-network (Wi-Fi) IPv4 address. */
object NetworkUtils {

    /**
     * Returns the first site-local IPv4 address of a non-loopback, up interface
     * (typically `wlan0` on Wi-Fi), or null if the device is not on a LAN.
     */
    fun getLocalIpv4(): String? {
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return null
            // Prefer wlan* interfaces, but accept any usable site-local IPv4.
            val candidates = ArrayList<Pair<String, String>>()
            for (nif in interfaces) {
                if (!nif.isUp || nif.isLoopback || nif.isVirtual) continue
                for (addr in nif.inetAddresses) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress && addr.isSiteLocalAddress) {
                        candidates.add(nif.name to (addr.hostAddress ?: continue))
                    }
                }
            }
            candidates.sortByDescending { it.first.startsWith("wlan") }
            return candidates.firstOrNull()?.second
        } catch (e: Exception) {
            return null
        }
    }
}
