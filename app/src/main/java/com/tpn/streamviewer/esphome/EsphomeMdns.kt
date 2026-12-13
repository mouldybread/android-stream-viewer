package com.tpn.streamviewer.esphome

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo

/**
 * Advertises `<name>._esphomelib._tcp` with Android's [NsdManager], so Home Assistant finds the
 * device on its own (#42, CP7). The records are [EsphomeMdnsRecord.txt].
 *
 * Adapted from `EspHomeMdns` in `libs/esphome-api-android` of GlassworksHQ/glassworks (MIT licence,
 * Copyright (c) 2026 aguilaair; see THIRD_PARTY_NOTICES.md). What is changed: it uses this app's
 * [DeviceIdentity] and record builder, has no `board` and no provisioning records, logs through a
 * function, and [stop] is safe when the registration has not finished.
 *
 * The SRV target is Android's own host name, not `<name>.local`: [NsdManager] has no way to set it
 * on Android 10. Glassworks ships the same and says Home Assistant takes the device name from the
 * hello once it connects. That is not verified for this app (docs/design/esphome-mdns.md).
 *
 * Android may rename the service ("name (2)") when the name is taken on the network.
 *
 * One registration at a time. Calls are synchronized, so any thread may call them.
 */
class EsphomeMdns(context: Context, private val log: (String) -> Unit = {}) {
    private val app = context.applicationContext ?: context

    // Made on first use: the NsdManager constructor waits for its channel to Android's NsdService.
    private val nsd: NsdManager? by lazy { app.getSystemService(Context.NSD_SERVICE) as? NsdManager }
    private var current: Registration? = null

    /** Advertises [identity] on [port]. Does nothing while already advertising. */
    @Synchronized
    fun start(identity: DeviceIdentity, port: Int, encrypted: Boolean = true) {
        if (current != null) return
        val manager = nsd ?: return log("mDNS: this device has no NsdManager")
        val info = NsdServiceInfo().apply {
            serviceName = identity.name
            serviceType = EsphomeMdnsRecord.SERVICE_TYPE
            setPort(port)
            for ((key, value) in EsphomeMdnsRecord.txt(identity, encrypted)) setAttribute(key, value)
        }
        val registration = Registration()
        try {
            manager.registerService(info, NsdManager.PROTOCOL_DNS_SD, registration)
            current = registration
        } catch (e: Exception) {
            log("mDNS: registerService threw ${e.javaClass.simpleName}")
        }
    }

    /** Stops advertising. Does nothing when not advertising. */
    @Synchronized
    fun stop() {
        val registration = current ?: return
        current = null
        // The flag is set first: a registration that finishes after this call removes itself.
        registration.cancelled = true
        if (registration.registered) unregister(registration)
    }

    private fun unregister(registration: Registration) {
        try {
            nsd?.unregisterService(registration)
        } catch (e: Exception) {
            // Both stop() and a late callback may get here; the second call is refused.
            log("mDNS: unregisterService threw ${e.javaClass.simpleName}")
        }
    }

    private inner class Registration : NsdManager.RegistrationListener {
        @Volatile var registered = false
        @Volatile var cancelled = false

        override fun onServiceRegistered(info: NsdServiceInfo) {
            registered = true
            log("mDNS: registered ${info.serviceName}.${EsphomeMdnsRecord.SERVICE_TYPE}")
            if (cancelled) unregister(this)
        }

        override fun onRegistrationFailed(info: NsdServiceInfo, errorCode: Int) {
            log("mDNS: registration failed ($errorCode)")
        }

        override fun onServiceUnregistered(info: NsdServiceInfo) {
            registered = false
            log("mDNS: unregistered ${info.serviceName}")
        }

        override fun onUnregistrationFailed(info: NsdServiceInfo, errorCode: Int) {
            log("mDNS: unregistration failed ($errorCode)")
        }
    }
}
