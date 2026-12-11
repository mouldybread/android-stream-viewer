package com.tpn.streamviewer.player

import org.json.JSONException
import org.json.JSONObject

/**
 * Reads the metrics message the stream page sends. The page is not trusted: the text is size
 * limited, a wrong type or a negative number becomes null, and nothing here throws.
 */
object PlaybackMetricsParser {
    private const val MAX_LENGTH = 2_000

    fun parse(json: String?, player: PlayerKind = PlayerKind.WEBVIEW): PlaybackMetrics {
        if (json.isNullOrBlank() || json.length > MAX_LENGTH) return PlaybackMetrics(player = player)
        val obj = try {
            JSONObject(json)
        } catch (e: JSONException) {
            return PlaybackMetrics(player = player)
        }
        return PlaybackMetrics(
            player = player,
            droppedFrames = obj.longOrNull("droppedFrames"),
            totalFrames = obj.longOrNull("totalFrames"),
            fps = obj.doubleOrNull("fps"),
            width = obj.longOrNull("width")?.toPositiveInt(),
            height = obj.longOrNull("height")?.toPositiveInt(),
            codec = obj.textOrNull("codec"),
            transport = obj.textOrNull("transport"),
            liveEdgeLagMs = obj.longOrNull("liveEdgeLagMs"),
            reconnects = obj.longOrNull("reconnects")?.coerceAtMost(Int.MAX_VALUE.toLong())?.toInt() ?: 0
        )
    }

    private fun Long.toPositiveInt(): Int? = if (this in 1..Int.MAX_VALUE) toInt() else null

    private fun JSONObject.longOrNull(key: String): Long? {
        if (isNull(key)) return null
        val value = opt(key) as? Number ?: return null
        val d = value.toDouble()
        if (d.isNaN() || d.isInfinite() || d < 0.0 || d > 9.0e15) return null
        return value.toLong()
    }

    private fun JSONObject.doubleOrNull(key: String): Double? {
        if (isNull(key)) return null
        val d = (opt(key) as? Number)?.toDouble() ?: return null
        return if (d.isNaN() || d.isInfinite() || d < 0.0) null else d
    }

    private fun JSONObject.textOrNull(key: String): String? {
        if (isNull(key)) return null
        val text = opt(key) as? String ?: return null
        return if (text.isEmpty() || text.length > 32) null else text
    }
}
