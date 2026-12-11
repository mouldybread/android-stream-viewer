package com.tpn.streamviewer.server

import android.content.Context
import android.util.Log

/** Builds the stream player page from assets/stream.html. Moved from AndroidWebServer.getStreamHtml. */
internal class StreamPage(
    private val context: Context,
    private val log: LogBuffer
) {
    private val tag = "AndroidWebServer"

    private fun addLog(message: String) = log.add(message)

    fun getStreamHtml(streamUrl: String, streamName: String, protocol: String): String {
        val forceWebRTC = protocol.equals("webrtc", ignoreCase = true)
        val forceMSE = protocol.equals("mse", ignoreCase = true)

        val safeStreamUrl = streamUrl.replace("\\", "\\\\").replace("'", "\\'")
        val safeStreamName = streamName.replace("\\", "\\\\").replace("'", "\\'")

        return try {
            val template = context.assets.open("stream.html").bufferedReader().use { it.readText() }
            val html = template
                .replace("{{STREAM_URL}}", safeStreamUrl)
                .replace("{{STREAM_NAME}}", safeStreamName)
                .replace("{{FORCE_WEBRTC}}", forceWebRTC.toString())
                .replace("{{FORCE_MSE}}", forceMSE.toString())

            if (html.contains("stun.l.google")) {
                Log.e(tag, "CRITICAL: HTML STILL CONTAINS STUN SERVER!")
                addLog("ERROR: STUN server found in HTML template!")
            } else {
                Log.d(tag, "STUN verification passed")
            }

            addLog("Stream HTML generated: Name: $safeStreamName, Protocol: $protocol")
            html
        } catch (e: Exception) {
            Log.e(tag, "Error loading stream template", e)
            addLog("ERROR loading stream.html: ${e.message}")
            "Error loading stream"
        }
    }
}
