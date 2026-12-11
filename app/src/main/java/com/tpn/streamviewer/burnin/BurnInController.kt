package com.tpn.streamviewer.burnin

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.webkit.WebView
import androidx.core.content.edit
import com.tpn.streamviewer.AndroidWebServer
import com.tpn.streamviewer.player.PlaceholderScreen
import com.tpn.streamviewer.player.PlayerController
import com.tpn.streamviewer.player.PlayerState

/** Burn-in protection. Moved from MainActivity (startBurnInProtection and related). */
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
    private val burnInInterval = INTERVAL_MINUTES * 60 * 1000L
    private val burnInDuration = DURATION_SECONDS * 1000L
    var burnInBlankActive = false
        private set

    fun startBurnInProtection() {
        val appPrefs = activity.getSharedPreferences("app_prefs", Context.MODE_PRIVATE)
        burnInProtectionEnabled = synchronized(appPrefs) {
            appPrefs.getBoolean("burn_in_protection", true)
        }

        if (!burnInProtectionEnabled) {
            Log.d(tag, "Burn-in protection disabled")
            return
        }

        Log.d(tag, "Burn-in protection enabled: 1 min blank every 2 hours")
        scheduleBurnInProtection()
    }

    private fun scheduleBurnInProtection() {
        if (!burnInProtectionEnabled) return

        burnInHandler.postDelayed({
            if (burnInProtectionEnabled && !isTourActive() && !burnInBlankActive) {
                triggerBurnInBlank()
            }
            scheduleBurnInProtection()
        }, burnInInterval)
    }

    private fun triggerBurnInBlank() {
        if (burnInBlankActive) return

        burnInBlankActive = true
        Log.d(tag, "Burn-in protection: Blanking screen for 1 minute")
        serverProvider()?.addLog("Burn-in protection: Screen blanked")

        activity.runOnUiThread {
            webView.loadDataWithBaseURL(null, "", "text/html", "UTF-8", null)
        }

        burnInHandler.postDelayed({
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
        }, burnInDuration)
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
            burnInHandler.removeCallbacksAndMessages(null)
        }
    }

    /** The burnInHandler line of MainActivity.onDestroy. */
    fun release() {
        burnInHandler.removeCallbacksAndMessages(null)
    }

    companion object {
        /** Blank every 2 hours. GET /api/burn-in/status reports these numbers. */
        const val INTERVAL_MINUTES = 120

        /** Each blank lasts 1 minute. */
        const val DURATION_SECONDS = 60
    }
}
