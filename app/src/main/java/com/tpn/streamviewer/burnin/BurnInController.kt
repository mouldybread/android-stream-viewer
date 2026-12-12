package com.tpn.streamviewer.burnin

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.webkit.WebView
import androidx.core.content.edit
import com.tpn.streamviewer.AndroidWebServer
import com.tpn.streamviewer.BuildConfig
import com.tpn.streamviewer.player.PlaceholderScreen
import com.tpn.streamviewer.player.PlayerController
import com.tpn.streamviewer.player.PlayerState

/**
 * Burn-in protection: the screen goes blank for [DURATION_SECONDS] every [INTERVAL_MINUTES].
 * There is only ever one schedule and one restore pending; both are tracked so they can be
 * cancelled. Main thread only.
 */
class BurnInController(
    private val activity: Activity,
    private val webView: WebView,
    private val serverProvider: () -> AndroidWebServer?,
    private val state: PlayerState,
    private val player: PlayerController,
    private val placeholder: PlaceholderScreen,
    private val isTourActive: () -> Boolean
) {
    private val tag = "StreamViewer"

    private var burnInProtectionEnabled = true
    private val burnInHandler = Handler(Looper.getMainLooper())
    private var burnInInterval = INTERVAL_MINUTES * 60 * 1000L
    private var burnInDuration = DURATION_SECONDS * 1000L
    private var scheduleRunnable: Runnable? = null
    private var restoreRunnable: Runnable? = null

    var burnInBlankActive = false
        private set

    fun startBurnInProtection() {
        val appPrefs = activity.getSharedPreferences("app_prefs", Context.MODE_PRIVATE)
        burnInProtectionEnabled = synchronized(appPrefs) {
            appPrefs.getBoolean("burn_in_protection", true)
        }

        if (!burnInProtectionEnabled) {
            Log.d(tag, "Burn-in protection disabled")
            cancelSchedule()
            return
        }

        Log.d(tag, "Burn-in protection enabled: ${burnInDuration / 1000} s blank every ${burnInInterval / 1000} s")
        scheduleBurnInProtection()
    }

    /**
     * For tests only: shortens the interval and the blank so an emulator test can see a whole blank
     * in seconds. A release build ignores it. Only a launch intent extra reaches it (see
     * DebugExtras), never a web route. It restarts the schedule with the new timings.
     */
    fun overrideTimingsForDebug(intervalSeconds: Long, durationSeconds: Long) {
        if (!BuildConfig.DEBUG) return
        burnInInterval = intervalSeconds * 1000L
        burnInDuration = durationSeconds * 1000L
        Log.d(tag, "Burn-in timings overridden for a test: $durationSeconds s every $intervalSeconds s")
        startBurnInProtection()
    }

    /** Replaces any pending schedule, so enabling twice never starts a second chain. */
    private fun scheduleBurnInProtection() {
        if (!burnInProtectionEnabled) return
        cancelSchedule()

        val next = Runnable {
            scheduleRunnable = null
            if (burnInProtectionEnabled && !isTourActive() && !burnInBlankActive) {
                triggerBurnInBlank()
            }
            scheduleBurnInProtection()
        }
        scheduleRunnable = next
        burnInHandler.postDelayed(next, burnInInterval)
    }

    private fun cancelSchedule() {
        scheduleRunnable?.let { burnInHandler.removeCallbacks(it) }
        scheduleRunnable = null
    }

    private fun triggerBurnInBlank() {
        if (burnInBlankActive) return

        burnInBlankActive = true
        Log.d(tag, "Burn-in protection: Blanking screen for 1 minute")
        serverProvider()?.addLog("Burn-in protection: Screen blanked")

        activity.runOnUiThread {
            // A native picture is on its own layer: stop it so the WebView, blanked below, is what shows.
            player.stopNative()
            webView.loadDataWithBaseURL(null, "", "text/html", "UTF-8", null)
        }

        val restore = Runnable { restoreDisplay() }
        restoreRunnable = restore
        burnInHandler.postDelayed(restore, burnInDuration)
    }

    /** Ends a blank, now or when its timer fires, and shows the stream or the placeholder again. */
    private fun restoreDisplay() {
        restoreRunnable?.let { burnInHandler.removeCallbacks(it) }
        restoreRunnable = null
        if (!burnInBlankActive) return

        burnInBlankActive = false
        Log.d(tag, "Burn-in protection: Restoring display")
        serverProvider()?.addLog("Burn-in protection: Display restored")

        activity.runOnUiThread {
            if (state.currentStreamName.isNotEmpty() && state.currentGo2rtcUrl.isNotEmpty()) {
                player.playStream(state.currentGo2rtcUrl, state.currentStreamName, state.currentProtocol, forceFullReload = true)
            } else {
                placeholder.show()
            }
        }
    }

    fun setBurnInProtection(enabled: Boolean) {
        burnInProtectionEnabled = enabled
        val appPrefs = activity.getSharedPreferences("app_prefs", Context.MODE_PRIVATE)
        synchronized(appPrefs) {
            appPrefs.edit { putBoolean("burn_in_protection", enabled) }
        }

        Log.d(tag, "Burn-in protection ${if (enabled) "enabled" else "disabled"}")
        serverProvider()?.addLog("Burn-in protection ${if (enabled) "enabled" else "disabled"}")

        if (enabled) {
            startBurnInProtection()
        } else {
            // Turning it off during a blank brings the picture back at once.
            cancelSchedule()
            restoreDisplay()
        }
    }

    /** Cancels the schedule and any pending restore. */
    fun release() {
        cancelSchedule()
        restoreRunnable?.let { burnInHandler.removeCallbacks(it) }
        restoreRunnable = null
    }

    companion object {
        /** Blank every 2 hours. GET /api/burn-in/status reports these numbers. */
        const val INTERVAL_MINUTES = 120

        /** Each blank lasts 1 minute. */
        const val DURATION_SECONDS = 60
    }
}
