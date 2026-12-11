package com.tpn.streamviewer.server

import androidx.core.content.edit
import com.tpn.streamviewer.burnin.BurnInController
import fi.iki.elonen.NanoHTTPD.IHTTPSession
import fi.iki.elonen.NanoHTTPD.Response
import fi.iki.elonen.NanoHTTPD.newFixedLengthResponse
import org.json.JSONObject

/** Burn-in protection routes. */
internal class BurnInHandlers(
    private val state: ServerState,
    private val log: LogBuffer
) {
    private val tag = "AndroidWebServer"

    private fun addLog(message: String) = log.add(message)

    fun handleGetBurnInStatus(): Response {
        val enabled = synchronized(state.appPrefs) {
            state.appPrefs.getBoolean("burn_in_protection", true)
        }

        // interval (minutes) and duration (seconds) keep their names for Home Assistant sensors;
        // the unit-named keys carry the same numbers, read from the controller's constants.
        val status = JSONObject().apply {
            put("enabled", enabled)
            put("interval", BurnInController.INTERVAL_MINUTES)
            put("duration", BurnInController.DURATION_SECONDS)
            put("intervalMinutes", BurnInController.INTERVAL_MINUTES)
            put("durationSeconds", BurnInController.DURATION_SECONDS)
        }
        return newFixedLengthResponse(Response.Status.OK, "application/json", status.toString())
    }

    fun handleToggleBurnIn(session: IHTTPSession): Response = guarded(log, tag, "Burn-in toggle") {
        val json = JsonBody.parseObject(extractPostData(session))
        val enabled = JsonBody.requireBoolean(json, "enabled")

        synchronized(state.appPrefs) {
            state.appPrefs.edit { putBoolean("burn_in_protection", enabled) }
        }
        state.burnInProtectionCallback?.invoke(enabled)

        addLog("Burn-in protection ${if (enabled) "enabled" else "disabled"}")
        Responses.success(
            "Burn-in protection ${if (enabled) "enabled" else "disabled"}",
            "enabled" to enabled
        )
    }
}
