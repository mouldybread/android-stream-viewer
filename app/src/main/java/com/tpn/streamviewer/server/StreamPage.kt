package com.tpn.streamviewer.server

import android.content.Context
import android.util.Log
import com.tpn.streamviewer.player.PlayerSettings

/**
 * Builds the stream player page from assets/stream.html (the shell), assets/player/stream.css and
 * assets/player/stream.js. Moved from AndroidWebServer.getStreamHtml.
 */
internal class StreamPage(
    private val context: Context,
    private val log: LogBuffer
) {
    private val tag = "AndroidWebServer"

    private fun addLog(message: String) = log.add(message)

    private fun readAsset(name: String): String =
        context.assets.open(name).bufferedReader().use { it.readText() }

    fun getStreamHtml(streamUrl: String, streamName: String, protocol: String): String {
        return try {
            val lowPower = PlayerSettings(
                context.getSharedPreferences("stream_settings", Context.MODE_PRIVATE)
            ).lowPower
            val html = StreamPageBuilder.build(
                readAsset("stream.html"),
                readAsset("player/stream.css"),
                readAsset("player/stream.js"),
                StreamPageBuilder.configJson(streamUrl, streamName, protocol, lowPower)
            )

            if (html.contains("stun.l.google")) {
                Log.e(tag, "CRITICAL: HTML STILL CONTAINS STUN SERVER!")
                addLog("ERROR: STUN server found in HTML template!")
            } else {
                Log.d(tag, "STUN verification passed")
            }

            addLog("Stream HTML generated: Name: $streamName, Protocol: $protocol")
            html
        } catch (e: Exception) {
            Log.e(tag, "Error loading stream template", e)
            addLog("ERROR loading the stream page: ${e.message}")
            "Error loading stream"
        }
    }
}
