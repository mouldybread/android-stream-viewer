package com.tpn.streamviewer.player

import android.os.Handler
import android.os.Looper
import android.util.Log
import android.webkit.WebView
import com.tpn.streamviewer.AndroidWebServer

/** Stream watchdog. Moved from MainActivity.startStreamHealthMonitoring and stopStreamHealthMonitoring. */
class StreamHealthMonitor(
    private val webView: WebView,
    private val state: PlayerState,
    private val serverProvider: () -> AndroidWebServer?,
    private val isBurnInBlankActive: () -> Boolean,
    private val recover: () -> Unit
) {
    private val tag = "StreamViewer"
    private val streamHealthHandler = Handler(Looper.getMainLooper())
    private val streamTimeout = 15000L // 15 seconds
    private var streamHealthCheckActive = false
    private var streamHealthGeneration = 0
    private var lastVideoTime = -1.0
    private var lastProgressAt = 0L
    private val healthCheckIntervalMs = 5000L

    /**
     * (Re)starts the stream health watchdog. Safe to call even if monitoring
     * is already running - it always tears down any previous chain first and
     * starts a brand new one tied to a fresh generation token.
     */
    fun start() {
        streamHealthHandler.removeCallbacksAndMessages(null)

        streamHealthCheckActive = true
        state.lastStreamActivity = System.currentTimeMillis()
        lastVideoTime = -1.0
        lastProgressAt = state.lastStreamActivity
        val myGeneration = ++streamHealthGeneration

        val checkRunnable = object : Runnable {
            override fun run() {
                if (!streamHealthCheckActive || myGeneration != streamHealthGeneration) {
                    return
                }

                try {
                    val timeSinceActivity = System.currentTimeMillis() - state.lastStreamActivity
                    if (timeSinceActivity > streamTimeout && state.currentStreamName.isNotEmpty()) {
                        Log.w(tag, "Stream appears frozen (${timeSinceActivity}ms since activity)")
                        serverProvider()?.addLog("Stream timeout detected - attempting recovery")

                        recover()
                    } else if (state.currentStreamName.isNotEmpty() && !state.pendingPlayRequest && !isBurnInBlankActive()) {
                        // Independent progress check: heartbeats can lie, currentTime cannot
                        webView.evaluateJavascript(
                            "(function(){var v=document.querySelector('video');return v?v.currentTime:-1;})()"
                        ) { result ->
                            if (myGeneration != streamHealthGeneration || !streamHealthCheckActive) {
                                return@evaluateJavascript
                            }
                            val t = result?.toDoubleOrNull() ?: -1.0
                            val now = System.currentTimeMillis()
                            if (t > lastVideoTime + 0.05 || t < lastVideoTime - 1.0) {
                                lastVideoTime = t
                                lastProgressAt = now
                            } else if (now - lastProgressAt > streamTimeout && !state.pendingPlayRequest) {
                                Log.w(tag, "No currentTime progress for ${now - lastProgressAt}ms (t=$t)")
                                serverProvider()?.addLog("Watchdog: playback stuck at t=$t for ${(now - lastProgressAt) / 1000}s - reloading")
                                recover()
                            }
                        }
                    }
                } catch (e: Exception) {
                    Log.e(tag, "Error during stream health check", e)
                }

                if (streamHealthCheckActive && myGeneration == streamHealthGeneration) {
                    streamHealthHandler.postDelayed(this, healthCheckIntervalMs)
                }
            }
        }

        streamHealthHandler.postDelayed(checkRunnable, healthCheckIntervalMs)
    }

    fun stop() {
        streamHealthCheckActive = false
        streamHealthGeneration++
        streamHealthHandler.removeCallbacksAndMessages(null)
    }
}
