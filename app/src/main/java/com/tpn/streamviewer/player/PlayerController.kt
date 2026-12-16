package com.tpn.streamviewer.player

import android.annotation.SuppressLint
import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import com.tpn.streamviewer.AndroidWebServer

/**
 * Starting, switching and reloading the stream. Moved from MainActivity (playStream and related).
 * A stream is shown either by the WebView page or, when the saved player is media3, by
 * [NativePlayback]; the choice is made for every play request.
 */
class PlayerController(
    private val activity: Activity,
    private val webView: WebView,
    private val statusOverlay: FrameLayout,
    private val errorTextView: TextView,
    private val ipTextView: TextView,
    private val state: PlayerState,
    private val native: NativePlayback,
    private val serverProvider: () -> AndroidWebServer?,
    private val isBurnInBlankActive: () -> Boolean
) {
    private val tag = "StreamViewer"

    // Debounce & rapid switch protection
    private val playStreamHandler = Handler(Looper.getMainLooper())
    private var scheduledPlayRunnable: Runnable? = null
    private var lastPlayTriggerTime: Long = 0L
    private val minSwitchIntervalMs: Long = 1200L

    // Full-reload scheduling
    private val reloadHandler = Handler(Looper.getMainLooper())
    private var scheduledReloadRunnable: Runnable? = null

    // True between onPause and the next onResume, so only a real return to the foreground replays.
    private var suspended = false

    private val health = StreamHealthMonitor(webView, state, serverProvider, isBurnInBlankActive) {
        recoverWithFullReload()
    }

    init {
        // After the native player gives up on a camera the same stream is played again, and the
        // selector then sends it to the WebView.
        native.onFailed = { recoverWithFullReload() }
    }

    fun recoverWithFullReload() {
        playStream(state.currentGo2rtcUrl, state.currentStreamName, state.currentProtocol, forceFullReload = true)
    }

    /**
     * Tells the server what is playing. A stream can start before the server exists (a launch
     * intent on a cold start runs before the service has built it), and the service builds a new
     * server after a restart, so this runs every time a server starts. Must run on the main thread.
     */
    fun publishState() {
        if (state.currentStreamName.isEmpty()) return
        val server = serverProvider() ?: return
        server.updatePlaybackState(state.currentStreamName, state.currentProtocol, state.currentGo2rtcUrl)
        server.setPlaybackMetricsProvider { native.metrics() }
    }

    /** The four lines handleIntent ran before starting a camera. */
    fun cancelPendingWork() {
        health.stop()
        scheduledReloadRunnable?.let { reloadHandler.removeCallbacks(it) }
        scheduledPlayRunnable?.let { playStreamHandler.removeCallbacks(it) }
        state.pendingPlayRequest = false
        native.stop()
    }

    /** The first two lines of MainActivity.onDestroy. */
    fun cancelScheduledPlayAndReload() {
        scheduledPlayRunnable?.let { playStreamHandler.removeCallbacks(it) }
        scheduledReloadRunnable?.let { reloadHandler.removeCallbacks(it) }
    }

    fun stopHealthMonitoring() {
        health.stop()
    }

    /** Burn-in blank: the native picture must go too, the WebView page is blanked by the caller. */
    fun stopNative() {
        native.stop()
    }

    fun suspendNative() {
        native.suspend()
    }

    fun resumeNative() {
        native.resume()
    }

    /**
     * The screen goes to the background. The watchdog stops, so it cannot reload a page whose
     * timers are frozen, and the native decoder is freed. The stream name is kept: it is what
     * [resumePlayback] replays.
     */
    fun suspendPlayback() {
        suspended = true
        health.stop()
        native.suspend()
    }

    /**
     * The screen is back. The last stream is played again through the normal play path, which
     * picks the player, resets the overlay and the surface and restarts the watchdog. Nothing is
     * replayed after a stop (the stream name is empty then), during a burn-in blank, or when this
     * is the first resume after startup (no pause came before it).
     */
    fun resumePlayback() {
        if (!suspended) return
        suspended = false
        if (state.currentStreamName.isEmpty() || isBurnInBlankActive()) return
        playStream(state.currentGo2rtcUrl, state.currentStreamName, state.currentProtocol, forceFullReload = true)
    }

    fun releaseNative() {
        native.release()
    }

    private fun cleanupWebView() {
        try {
            activity.runOnUiThread {
                webView.stopLoading()
                Log.d(tag, "WebView softly cleaned up")
            }
        } catch (e: Exception) {
            Log.e(tag, "Error cleaning up WebView", e)
        }
    }

    @SuppressLint("SetTextI18n")
    fun playStream(
        go2rtcUrl: String,
        streamName: String,
        protocol: String = "mse",
        forceFullReload: Boolean = false
    ) {
        // Cancel any pending switch that hasn't executed yet (debounce)
        scheduledPlayRunnable?.let { playStreamHandler.removeCallbacks(it) }

        val now = System.currentTimeMillis()
        val timeSinceLast = now - lastPlayTriggerTime

        if (timeSinceLast < minSwitchIntervalMs && !forceFullReload && state.currentStreamName.isNotEmpty()) {
            val waitTime = minSwitchIntervalMs - timeSinceLast

            Log.d(tag, "Throttling rapid switch request by ${waitTime}ms to protect hardware decoder")

            val scheduledRunnable = Runnable {
                executePlayStream(go2rtcUrl, streamName, protocol, forceFullReload)
            }
            scheduledPlayRunnable = scheduledRunnable
            playStreamHandler.postDelayed(scheduledRunnable, waitTime)
        } else {
            executePlayStream(go2rtcUrl, streamName, protocol, forceFullReload)
        }
    }

    private fun executePlayStream(
        go2rtcUrl: String,
        streamName: String,
        protocol: String,
        forceFullReload: Boolean
    ) {
        lastPlayTriggerTime = System.currentTimeMillis()

        // CACHE OLD STATE FOR EVALUATION BEFORE OVERWRITING
        val isFirstLoad = state.currentStreamName.isEmpty()
        val sameProtocol = protocol == state.currentProtocol
        val canAttemptInPlaceSwitch = !forceFullReload && !isFirstLoad && sameProtocol && !state.pendingPlayRequest

        // STATE UPDATED IMMEDIATELY TO PREVENT RACE CONDITIONS ON ERROR INTERCEPTS
        state.currentGo2rtcUrl = go2rtcUrl
        state.currentStreamName = streamName
        state.currentProtocol = protocol
        serverProvider()?.updatePlaybackState(streamName, protocol, go2rtcUrl)
        // The server instance can change (the service restarts it), so it is told every time.
        serverProvider()?.setPlaybackMetricsProvider { native.metrics() }

        try {
            Log.d(tag, "=== Play Stream Request ===")
            Log.d(tag, "go2rtc URL: $go2rtcUrl")
            Log.d(tag, "Stream Name: $streamName")
            Log.d(tag, "Protocol: $protocol")

            statusOverlay.visibility = View.VISIBLE
            errorTextView.visibility = View.GONE
            ipTextView.visibility = View.GONE

            health.stop()

            if (native.wants(streamName)) {
                scheduledReloadRunnable?.let { reloadHandler.removeCallbacks(it) }
                state.pendingPlayRequest = false
                Log.d(tag, "Playing with the native player")
                native.start(PlayRequest(go2rtcUrl, streamName, protocol, native.lowPower()))
                return
            }
            // Not native: make sure the WebView is the visible layer again.
            native.stop()

            var normalizedUrl = go2rtcUrl.trim().trimEnd('/')

            if (!normalizedUrl.startsWith("http://") && !normalizedUrl.startsWith("https://")) {
                normalizedUrl = "http://$normalizedUrl"
                Log.d(tag, "Added http:// prefix")
            }

            val wsProtocol = if (normalizedUrl.startsWith("https://")) "wss://" else "ws://"
            val serverUrl = normalizedUrl
                .removePrefix("http://")
                .removePrefix("https://")
                .trimEnd('/')

            val streamUrl = "$wsProtocol$serverUrl/api/ws?src=$streamName"

            Log.d(tag, "Normalized URL: $normalizedUrl")
            Log.d(tag, "WebSocket URL: $streamUrl")

            if (canAttemptInPlaceSwitch) {
                val escapedUrl = streamUrl
                    .replace("\\", "\\\\")
                    .replace("'", "\\'")
                val escapedName = streamName
                    .replace("\\", "\\\\")
                    .replace("'", "\\'")

                Log.d(tag, "Dispatching in-place stream switch")

                webView.evaluateJavascript(
                    "(function(){ if (typeof switchStream === 'function') { return switchStream('$escapedUrl', '$escapedName'); } return null; })();"
                ) { result ->
                    if (result == "true") {
                        Log.d(tag, "In-place stream switch succeeded")
                        state.lastStreamActivity = System.currentTimeMillis()
                        statusOverlay.visibility = View.GONE
                        errorTextView.visibility = View.GONE
                        health.start()
                    } else {
                        Log.w(tag, "switchStream unavailable, falling back to full reload")
                        loadStreamFullReload(
                            go2rtcUrl,
                            streamName,
                            protocol,
                            normalizedUrl,
                            streamUrl
                        )
                    }
                }
            } else {
                loadStreamFullReload(
                    go2rtcUrl,
                    streamName,
                    protocol,
                    normalizedUrl,
                    streamUrl
                )
            }
        } catch (e: Exception) {
            Log.e(tag, "Error playing stream", e)
            serverProvider()?.addLog("Play error: ${e.message}")
            statusOverlay.visibility = View.GONE
            errorTextView.text = "Play error: ${e.message}"
            errorTextView.visibility = View.VISIBLE
            Toast.makeText(activity, "Play error: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    @SuppressLint("SetTextI18n")
    private fun loadStreamFullReload(
        go2rtcUrl: String,
        streamName: String,
        protocol: String,
        normalizedUrl: String,
        streamUrl: String
    ) {
        scheduledReloadRunnable?.let { reloadHandler.removeCallbacks(it) }

        state.pendingPlayRequest = true

        webView.evaluateJavascript(
            "(function(){ if (window.stopStream) { window.stopStream(); } var v = document.querySelector('video'); if (v) { v.pause(); v.src = ''; v.srcObject = null; } })();",
            null
        )

        cleanupWebView()

        val reloadRunnable = Runnable {
            // Note: State is now updated in executePlayStream, before this runnable
            val html = serverProvider()?.getStreamHtml(streamUrl, streamName, protocol) ?: ""

            if (html.isBlank()) {
                Log.e(tag, "Generated stream HTML was blank")
                serverProvider()?.addLog("Generated stream HTML was blank")
                statusOverlay.visibility = View.GONE
                errorTextView.text = "Failed to generate stream page"
                errorTextView.visibility = View.VISIBLE
                state.pendingPlayRequest = false
                return@Runnable
            }

            Log.d(tag, "HTML length: ${html.length} characters")

            try {
                val baseUrl = "$normalizedUrl/"
                webView.loadDataWithBaseURL(baseUrl, html, "text/html", "UTF-8", null)
                Log.d(tag, "Stream HTML loaded into WebView (full reload)")

                state.lastStreamActivity = System.currentTimeMillis()
                errorTextView.visibility = View.GONE
                health.start()
            } catch (e: Exception) {
                Log.e(tag, "Error loading HTML into WebView", e)
                serverProvider()?.addLog("WebView load error: ${e.message}")
                statusOverlay.visibility = View.GONE
                errorTextView.text = "WebView load error: ${e.message}"
                errorTextView.visibility = View.VISIBLE
                health.start()
            } finally {
                state.pendingPlayRequest = false
            }
        }

        scheduledReloadRunnable = reloadRunnable
        reloadHandler.postDelayed(reloadRunnable, 300)
    }
}
