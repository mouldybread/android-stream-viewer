package com.tpn.streamviewer.net

import android.os.SystemClock
import android.util.Log
import java.net.Inet4Address
import java.net.NetworkInterface

/** Every IPv4 address of this device, for the server's Host check. Cached for a few seconds. */
object DeviceAddresses {
    private const val TAG = "DeviceAddresses"
    private const val TTL_MS = 5_000L

    @Volatile
    private var cached: Set<String> = emptySet()

    @Volatile
    private var cachedAt = 0L

    fun get(): Set<String> {
        val now = SystemClock.elapsedRealtime()
        val current = cached
        if (current.isNotEmpty() && now - cachedAt < TTL_MS) {
            return current
        }
        val found = HashSet<String>()
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            while (interfaces != null && interfaces.hasMoreElements()) {
                val addresses = interfaces.nextElement().inetAddresses
                while (addresses.hasMoreElements()) {
                    val address = addresses.nextElement()
                    val text = address.hostAddress
                    if (address is Inet4Address && text != null) {
                        found.add(text)
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error listing device addresses", e)
            return current
        }
        cached = found
        cachedAt = now
        return found
    }
}
