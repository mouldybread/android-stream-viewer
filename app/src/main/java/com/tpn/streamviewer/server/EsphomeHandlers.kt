package com.tpn.streamviewer.server

import com.tpn.streamviewer.esphome.EsphomeAdmin
import fi.iki.elonen.NanoHTTPD.IHTTPSession
import fi.iki.elonen.NanoHTTPD.Response
import org.json.JSONObject

/** What a POST /api/esphome/settings body asks for. */
internal data class EsphomeSettingsChange(val enabled: Boolean)

internal object EsphomeRequest {
    /** Reads the body, or throws a [BadRequest] that names the problem. */
    fun parse(json: JSONObject): EsphomeSettingsChange =
        EsphomeSettingsChange(JsonBody.requireBoolean(json, "enabled"))
}

internal object EsphomeJson {
    /** The status answer. It never holds the key. */
    fun status(status: EsphomeAdmin.Status): JSONObject = JSONObject()
        .put("enabled", status.enabled)
        .put("running", status.running)
        .put("name", status.name)
        .put("port", status.port)
        .put("clients", status.clients)
}

/**
 * The routes of the Home Assistant (ESPHome) box (#42, CP8). The key is in the answer of two
 * routes only: GET /api/esphome/key and POST /api/esphome/regenerate-key. No log line, status
 * answer or error message holds it.
 */
internal class EsphomeHandlers(
    private val admin: EsphomeAdmin,
    private val log: LogBuffer
) {
    private val tag = "AndroidWebServer"

    fun handleGetStatus(): Response = guarded(log, tag, "ESPHome status") {
        Responses.json(Response.Status.OK, EsphomeJson.status(admin.status()))
    }

    fun handleSetSettings(session: IHTTPSession): Response = guarded(log, tag, "ESPHome settings") {
        val change = EsphomeRequest.parse(JsonBody.parseObject(extractPostData(session)))
        admin.setEnabled(change.enabled)
        log.add("ESPHome API turned " + if (change.enabled) "on" else "off")
        Responses.success("ESPHome API settings saved", "enabled" to change.enabled)
    }

    fun handleGetKey(): Response = guarded(log, tag, "ESPHome key") {
        Responses.json(Response.Status.OK, JSONObject().put("key", admin.key()))
    }

    fun handleRegenerateKey(): Response = guarded(log, tag, "ESPHome key change") {
        val result = admin.regenerateKey()
        log.add("ESPHome key regenerated, ${result.disconnected} clients disconnected")
        Responses.success(
            "New key made",
            "key" to result.key,
            "disconnected" to result.disconnected
        )
    }
}
