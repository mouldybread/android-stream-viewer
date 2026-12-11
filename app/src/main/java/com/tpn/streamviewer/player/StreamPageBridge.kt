package com.tpn.streamviewer.player

import android.app.Activity
import android.util.Log
import android.view.View
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.widget.FrameLayout
import com.tpn.streamviewer.AndroidWebServer

/**
 * The AndroidInterface object that the stream page calls.
 *
 * The page owns its retries now (one state machine, one backoff), so it reports its state and its
 * metrics here instead of calling [onStreamError] for every stall. [onStreamError] stays for
 * pages that still use it.
 */
class StreamPageBridge(
    private val activity: Activity,
    private val state: PlayerState,
    @Suppress("unused") private val webView: WebView,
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

    /** The page's own state: idle, connecting, playing, backoff or stopped. */
    @Suppress("unused")
    @JavascriptInterface
    fun onStreamState(pageState: String?) {
        when (pageState) {
            "connecting", "backoff" -> if (state.pageRecoveringSince == 0L) {
                state.pageRecoveringSince = System.currentTimeMillis()
            }
            "playing", "stopped", "idle" -> state.pageRecoveringSince = 0L
            else -> Unit
        }
    }

    /** A JSON object with the page's playback numbers; see PlaybackMetricsParser. */
    @Suppress("unused")
    @JavascriptInterface
    fun onPlaybackMetrics(json: String?) {
        state.webMetrics = PlaybackMetricsParser.parse(json, PlayerKind.WEBVIEW)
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
