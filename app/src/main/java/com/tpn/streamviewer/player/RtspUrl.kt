package com.tpn.streamviewer.player

import java.net.URI
import java.net.URISyntaxException
import java.net.URLEncoder

/** Builds the RTSP address of a go2rtc stream from the saved go2rtc address. */
object RtspUrl {
    /** go2rtc listens for RTSP on this port unless its configuration says otherwise. */
    const val DEFAULT_PORT = 8554

    /**
     * `rtsp://<host>:<port>/<stream>`. The host comes from [go2rtcUrl] (a missing http:// is
     * added; credentials, port and path in that address are dropped) and the stream name is
     * percent-encoded. Returns null when the address, the name or the port is not usable.
     */
    fun build(go2rtcUrl: String, streamName: String, port: Int = DEFAULT_PORT): String? {
        val text = go2rtcUrl.trim()
        if (text.isEmpty() || streamName.isBlank()) return null
        if (port !in 1..65535) return null

        val withScheme = if (text.contains("://")) text else "http://$text"
        val host = try {
            URI(withScheme).host
        } catch (e: URISyntaxException) {
            null
        }
        if (host.isNullOrEmpty()) return null

        val name = URLEncoder.encode(streamName, "UTF-8").replace("+", "%20")
        return "rtsp://$host:$port/$name"
    }
}
