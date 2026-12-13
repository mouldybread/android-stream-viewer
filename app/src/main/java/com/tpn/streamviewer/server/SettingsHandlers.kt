package com.tpn.streamviewer.server

import fi.iki.elonen.NanoHTTPD.IHTTPSession
import fi.iki.elonen.NanoHTTPD.Response
import org.json.JSONObject

/** The player, low-power and tour interval settings routes. */
internal class SettingsHandlers(
    private val state: ServerState,
    private val log: LogBuffer
) {
    private val tag = "AndroidWebServer"

    fun handleGetSettings(): Response {
        val body = JSONObject()
            .put("player", state.playerSettings.player.id)
            .put("lowPower", state.playerSettings.lowPower)
            .put("tourInterval", TourInterval.read(state.appPrefs))
        return Responses.json(Response.Status.OK, body)
    }

    fun handleSetSettings(session: IHTTPSession): Response = guarded(log, tag, "Settings") {
        val change = SettingsRequest.parse(JsonBody.parseObject(extractPostData(session)))
        state.playerSettings.update(change.player, change.lowPower)
        change.tourInterval?.let { TourInterval.write(state.appPrefs, it) }

        val player = state.playerSettings.player
        val lowPower = state.playerSettings.lowPower
        val tourInterval = TourInterval.read(state.appPrefs)
        log.add("Settings saved: player=${player.id}, lowPower=$lowPower, tourInterval=$tourInterval")
        Responses.success("Settings saved", "player" to player.id, "lowPower" to lowPower, "tourInterval" to tourInterval)
    }
}
