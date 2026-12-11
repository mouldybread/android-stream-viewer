package com.tpn.streamviewer.server

import fi.iki.elonen.NanoHTTPD.IHTTPSession
import fi.iki.elonen.NanoHTTPD.Response
import org.json.JSONObject

/** The player and low-power settings routes. */
internal class SettingsHandlers(
    private val state: ServerState,
    private val log: LogBuffer
) {
    private val tag = "AndroidWebServer"

    fun handleGetSettings(): Response {
        val body = JSONObject()
            .put("player", state.playerSettings.player.id)
            .put("lowPower", state.playerSettings.lowPower)
        return Responses.json(Response.Status.OK, body)
    }

    fun handleSetSettings(session: IHTTPSession): Response = guarded(log, tag, "Settings") {
        val change = SettingsRequest.parse(JsonBody.parseObject(extractPostData(session)))
        state.playerSettings.update(change.player, change.lowPower)

        val player = state.playerSettings.player
        val lowPower = state.playerSettings.lowPower
        log.add("Settings saved: player=${player.id}, lowPower=$lowPower")
        Responses.success("Settings saved", "player" to player.id, "lowPower" to lowPower)
    }
}
