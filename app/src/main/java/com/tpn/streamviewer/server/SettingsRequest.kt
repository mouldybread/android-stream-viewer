package com.tpn.streamviewer.server

import com.tpn.streamviewer.esphome.entities.HomeEntities
import com.tpn.streamviewer.player.PlayerKind
import org.json.JSONObject

/** What a POST /api/settings body asks for. A null field was not sent. */
internal data class SettingsChange(val player: PlayerKind?, val lowPower: Boolean?, val tourInterval: Int? = null)

internal object SettingsRequest {
    /** Reads the body, or throws a [BadRequest] that names the problem. */
    fun parse(json: JSONObject): SettingsChange {
        val hasPlayer = !json.isNull("player")
        val hasLowPower = !json.isNull("lowPower")
        val hasTourInterval = !json.isNull("tourInterval")
        if (!hasPlayer && !hasLowPower && !hasTourInterval) {
            throw BadRequest("Send at least one of 'player', 'lowPower' or 'tourInterval'")
        }

        val player = if (hasPlayer) {
            val text = JsonBody.requireString(json, "player")
            PlayerKind.parse(text) ?: throw BadRequest("Field 'player' must be webview or media3")
        } else {
            null
        }
        val lowPower = if (hasLowPower) JsonBody.requireBoolean(json, "lowPower") else null
        val tourInterval = if (hasTourInterval) {
            JsonBody.optInt(
                json, "tourInterval", HomeEntities.MIN_TOUR_INTERVAL,
                HomeEntities.MIN_TOUR_INTERVAL, HomeEntities.MAX_TOUR_INTERVAL
            )
        } else {
            null
        }
        return SettingsChange(player, lowPower, tourInterval)
    }
}
