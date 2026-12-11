package com.tpn.streamviewer.server

import com.tpn.streamviewer.player.PlaybackMetrics
import org.json.JSONObject

/** The `playback` object of GET /api/status. A value the player cannot report is JSON null. */
internal object PlaybackJson {
    fun toJson(metrics: PlaybackMetrics): JSONObject {
        val out = JSONObject()
        for ((key, value) in metrics.toMap()) {
            out.put(key, value ?: JSONObject.NULL)
        }
        return out
    }
}
