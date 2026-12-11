package com.tpn.streamviewer.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.ContextCompat

/**
 * Starts the service, and so the web server, after a reboot. It does not open the screen: Android
 * 10 and later do not let an app open an Activity from the background.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_BOOT_COMPLETED) return
        try {
            ContextCompat.startForegroundService(context, Intent(context, StreamViewerService::class.java))
        } catch (e: Exception) {
            Log.e("BootReceiver", "Could not start the service after boot", e)
        }
    }
}
