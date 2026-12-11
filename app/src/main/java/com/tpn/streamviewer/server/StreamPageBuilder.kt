package com.tpn.streamviewer.server

import org.json.JSONObject

/**
 * Assembles the stream page from the shell (assets/stream.html), the style and the script. The
 * stream address and name reach the script as a JSON block that the script parses, never as text
 * pasted into code, so a stream name cannot end the string or the script element.
 */
internal object StreamPageBuilder {
    private val PLACEHOLDER = Regex("\\{\\{(STREAM_CSS|STREAM_JS|CONFIG_JSON)\\}\\}")

    /** Fills each placeholder once. Text that was inserted is not searched for placeholders again. */
    fun build(shell: String, css: String, js: String, configJson: String): String {
        val values = mapOf("STREAM_CSS" to css, "STREAM_JS" to js, "CONFIG_JSON" to configJson)
        return PLACEHOLDER.replace(shell) { values.getValue(it.groupValues[1]) }
    }

    /**
     * The page configuration. Every less-than sign is written as a unicode escape, so the block can
     * never contain a closing script tag, and the line separators that older engines reject are
     * escaped too.
     */
    fun configJson(streamUrl: String, streamName: String, protocol: String, lowPower: Boolean): String {
        val wanted = protocol.lowercase()
        return JSONObject()
            .put("streamUrl", streamUrl)
            .put("streamName", streamName)
            .put("forceWebRTC", wanted == "webrtc")
            .put("forceMSE", wanted == "mse")
            .put("audio", false)
            .put("lowPower", lowPower)
            .toString()
            .replace("<", "\\u003c")
            .replace("\u2028", "\\u2028")
            .replace("\u2029", "\\u2029")
    }
}
