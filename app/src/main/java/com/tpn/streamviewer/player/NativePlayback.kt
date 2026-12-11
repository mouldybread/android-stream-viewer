package com.tpn.streamviewer.player

import android.content.Context
import android.util.Log
import android.view.SurfaceView
import android.view.View
import android.webkit.WebView
import android.widget.FrameLayout
import com.tpn.streamviewer.AndroidWebServer

/**
 * Switches between the WebView and the native (Media3) player. [PlayerController] asks [wants]
 * for every play request; when it answers true it calls [start], otherwise it calls [stop] and
 * carries on with the WebView page.
 *
 * A native player that keeps failing is skipped for that camera by [selector] (one exhausted
 * start sequence is enough), and [onFailed] asks the controller to play the stream again, which
 * then goes to the WebView. Main thread only, except [metrics].
 */
class NativePlayback(
    context: Context,
    private val webView: WebView,
    private val surface: SurfaceView,
    private val statusOverlay: FrameLayout,
    private val state: PlayerState,
    private val settings: PlayerSettings,
    private val serverProvider: () -> AndroidWebServer?
) : StreamPlayerListener {
    private val tag = "StreamViewer"

    val selector = PlayerSelector(maxFailures = 1)
    private val media3 = Media3Player(context, surface)

    private var active = false
    private var lastRequest: PlayRequest? = null

    /** Set by the controller: play the current stream again after the native player gave up. */
    var onFailed: (() -> Unit)? = null

    init {
        media3.listener = this
    }

    fun lowPower(): Boolean = settings.lowPower

    /** True when [streamName] should be shown by the native player now. */
    fun wants(streamName: String): Boolean {
        selector.globalDefault = settings.player
        return selector.choose(streamName) == PlayerKind.MEDIA3
    }

    fun start(request: PlayRequest) {
        lastRequest = request
        active = true
        state.webMetrics = PlaybackMetrics.NONE
        state.pageRecoveringSince = 0L
        // Loading an empty page closes the stream page, with its socket and timers.
        webView.loadDataWithBaseURL(null, "", "text/html", "UTF-8", null)
        webView.visibility = View.GONE
        surface.visibility = View.VISIBLE
        statusOverlay.visibility = View.VISIBLE
        media3.start(request)
    }

    /**
     * Stops the native player and gives the screen back to the WebView. Safe when idle. The page's
     * numbers belong to the stream that is going away, so they are cleared too.
     */
    fun stop() {
        active = false
        lastRequest = null
        state.webMetrics = PlaybackMetrics.NONE
        state.pageRecoveringSince = 0L
        media3.stop()
        surface.visibility = View.GONE
        webView.visibility = View.VISIBLE
    }

    /** The screen is going to the background: free the decoder but remember the stream. */
    fun suspend() {
        if (active) media3.stop()
    }

    fun resume() {
        if (!active) return
        lastRequest?.let { media3.start(it) }
    }

    fun release() {
        active = false
        lastRequest = null
        media3.release()
    }

    /** What GET /api/status reports as `playback`. */
    fun metrics(): PlaybackMetrics = when {
        active -> media3.metrics()
        state.currentStreamName.isNotEmpty() -> state.webMetrics.copy(player = PlayerKind.WEBVIEW)
        else -> PlaybackMetrics.NONE
    }

    override fun onPhase(kind: PlayerKind, phase: PlayerPhase) {
        val key = lastRequest?.streamName ?: state.currentStreamName
        when (phase) {
            PlayerPhase.PLAYING -> {
                selector.reportSuccess(key, kind)
                state.lastStreamActivity = System.currentTimeMillis()
                statusOverlay.visibility = View.GONE
            }
            PlayerPhase.FAILED -> {
                selector.reportFailure(key, kind)
                Log.w(tag, "Media3 gave up on $key, using the WebView")
                serverProvider()?.addLog("Media3 failed for $key, using the WebView for a while")
                onFailed?.invoke()
            }
            else -> Unit
        }
    }
}
