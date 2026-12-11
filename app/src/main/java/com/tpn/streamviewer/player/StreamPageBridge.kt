package com.tpn.streamviewer.player

import android.app.Activity
import android.util.Log
import android.view.View
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.widget.FrameLayout
import com.tpn.streamviewer.AndroidWebServer

/**
 * The AndroidInterface object that stream.html calls. Moved from the anonymous object
 * in MainActivity.onCreate; the method names and bodies are unchanged.
 */
class StreamPageBridge(
    private val activity: Activity,
    private val state: PlayerState,
    private val webView: WebView,
    private val statusOverlay: FrameLayout,
    private val serverProvider: () -> AndroidWebServer?,
    private val recover: () -> Unit
) {
    private val tag = "StreamViewer"
    private val errorRecoveryCooldownMs = 5000L

    @Suppress("unused")
    @JavascriptInterface
    fun onStreamPlaying() {
        activity.runOnUiThread {
            state.lastStreamActivity = System.currentTimeMillis()
            Log.d(tag, "Stream heartbeat received")

            if (statusOverlay.visibility == View.VISIBLE) {
                statusOverlay.visibility = View.GONE
            }
        }
    }

    @Suppress("unused")
    @JavascriptInterface
    fun onStreamError(message: String) {
        activity.runOnUiThread {
            Log.e(tag, "Stream error from JS: $message")
            serverProvider()?.addLog("Stream error: $message")

            // IGNORING EXPECTED TEARDOWN ERRORS
            if (message.contains("Empty src attribute") || state.pendingPlayRequest) {
                Log.d(tag, "Ignoring expected error during stream teardown")
                return@runOnUiThread
            }

            if (message.contains("PIPELINE_ERROR_DECODE") || message.contains("MEDIA_ERR_DECODE")) {
                Log.w(tag, "Decode error detected, switching to software layer type")
                webView.setLayerType(View.LAYER_TYPE_SOFTWARE, null)
            }

            val now = System.currentTimeMillis()
            if (now - state.lastErrorRecoveryTime > errorRecoveryCooldownMs) {
                state.lastErrorRecoveryTime = now
                Log.w(tag, "JS reported stream error - forcing recovery reload")
                serverProvider()?.addLog("Forcing recovery reload due to JS-reported stall")
                recover()
            } else {
                Log.d(tag, "Skipping forced recovery - within cooldown window")
            }
        }
    }
}
