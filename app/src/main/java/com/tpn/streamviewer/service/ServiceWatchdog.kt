package com.tpn.streamviewer.service

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat

/**
 * A second way back for the service. When the system kills the process, START_STICKY asks it to
 * restart the service, but on Android 8 to 10 it can stop that restarted service again at once as
 * "app idle" (seen on API 29 after a reboot), before any of the app's code runs. An alarm lives in
 * the system, not in the process, so it survives the kill. Each time it fires it sets the next one
 * and starts the service, so the web server is back within [INTERVAL_MS] even if the restart was
 * refused. A force-stop removes the alarm, as it should.
 */
object ServiceWatchdog {
    const val ACTION = "com.tpn.streamviewer.WATCHDOG"
    private const val TAG = "ServiceWatchdog"
    private const val INTERVAL_MS = 30_000L

    fun arm(context: Context) {
        try {
            val alarms = context.getSystemService(AlarmManager::class.java) ?: return
            alarms.setAndAllowWhileIdle(
                AlarmManager.ELAPSED_REALTIME_WAKEUP,
                SystemClock.elapsedRealtime() + INTERVAL_MS,
                pendingIntent(context)
            )
        } catch (e: Exception) {
            Log.w(TAG, "Could not set the watchdog alarm", e)
        }
    }

    fun cancel(context: Context) {
        try {
            context.getSystemService(AlarmManager::class.java)?.cancel(pendingIntent(context))
        } catch (e: Exception) {
            Log.w(TAG, "Could not cancel the watchdog alarm", e)
        }
    }

    private fun pendingIntent(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context,
        0,
        Intent(context, WatchdogReceiver::class.java).setAction(ACTION),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )
}

/** Receives the watchdog alarm: sets the next one, then starts the service (a no-op when it runs). */
class WatchdogReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != ServiceWatchdog.ACTION) return
        ServiceWatchdog.arm(context)
        try {
            ContextCompat.startForegroundService(context, Intent(context, StreamViewerService::class.java))
        } catch (e: Exception) {
            // Android 12 and later can refuse a foreground service start from the background.
            Log.w("WatchdogReceiver", "Could not start the service from the watchdog", e)
        }
    }
}
