package com.tpn.streamviewer.server

import androidx.core.content.edit
import com.tpn.streamviewer.security.CameraInput
import com.tpn.streamviewer.security.Redact
import com.tpn.streamviewer.security.UrlCheck
import com.tpn.streamviewer.security.UrlPolicy
import fi.iki.elonen.NanoHTTPD.IHTTPSession
import fi.iki.elonen.NanoHTTPD.Response
import fi.iki.elonen.NanoHTTPD.newFixedLengthResponse
import org.json.JSONObject

/** Stream config, stop, playback status and default-stream routes. */
internal class StreamHandlers(
    private val state: ServerState,
    private val log: LogBuffer,
    private val urlPolicy: UrlPolicy,
    private val onStreamConfig: (String, String, String) -> Boolean,
    private val onStop: () -> Unit
) {
    private val tag = "AndroidWebServer"

    private fun addLog(message: String) = log.add(message)

    /** 200 when the screen plays it, 202 when the screen is not open and the command is kept. */
    fun handleStreamConfig(session: IHTTPSession): Response = guarded(log, tag, "Stream config") {
        val json = JsonBody.parseObject(extractPostData(session))
        val rawUrl = JsonBody.requireString(json, "go2rtcUrl")
        val streamName = JsonBody.requireString(json, "streamName")
        val protocol = JsonBody.optString(json, "protocol", "mse")

        val go2rtcUrl = when (val check = urlPolicy.check(rawUrl)) {
            is UrlCheck.Ok -> check.url
            is UrlCheck.Rejected -> throw BadRequest(check.reason)
        }
        if (!CameraInput.isValidStreamName(streamName)) throw BadRequest("Invalid stream name")
        if (!CameraInput.isValidProtocol(protocol)) throw BadRequest("Invalid protocol")

        state.go2rtcServerUrl = go2rtcUrl
        val shown = onStreamConfig(go2rtcUrl, streamName, protocol)
        if (shown) {
            state.currentStreamName = streamName
            state.currentProtocol = protocol
            addLog("Playing: $streamName from ${Redact.url(go2rtcUrl)} (protocol: $protocol)")
            Responses.success("Playing $streamName", "streamName" to streamName, "protocol" to protocol)
        } else {
            addLog("Queued: $streamName (the screen is not open)")
            Responses.queued(
                "Queued: the Stream Viewer screen is not open. $streamName plays when it opens.",
                "streamName" to streamName,
                "protocol" to protocol
            )
        }
    }

    /** Stops a running tour and playback, and returns the screen to the idle placeholder. */
    fun handleStop(): Response = guarded(log, tag, "Stop") {
        state.currentStreamName = null
        state.currentProtocol = null
        addLog("Stop requested")
        onStop()
        Responses.success("Stopped", "playing" to false, "tourActive" to false)
    }

    fun handleGetStatus(): Response {
        val status = JSONObject().apply {
            put("playing", state.currentStreamName != null)
            put("streamName", state.currentStreamName ?: JSONObject.NULL)
            put("protocol", state.currentProtocol ?: JSONObject.NULL)
            put("tourActive", state.isTourActive())
            put("go2rtcUrl", Redact.url(state.go2rtcServerUrl))
            put("defaultStream", state.defaultStreamName ?: JSONObject.NULL)
            put("displayAttached", state.isDisplayAttached())
            put("player", state.playerSettings.player.id)
            put("lowPower", state.playerSettings.lowPower)
            put("tourInterval", TourInterval.read(state.appPrefs))
            put("playback", PlaybackJson.toJson(state.playbackMetrics()))
        }
        return newFixedLengthResponse(Response.Status.OK, "application/json", status.toString())
    }

    fun handleSetDefault(session: IHTTPSession): Response = guarded(log, tag, "Set default") {
        val json = JsonBody.parseObject(extractPostData(session))
        if (!json.has("streamName")) throw BadRequest("Missing required field 'streamName'")

        // An explicit null clears the default.
        val requested: String? = if (json.isNull("streamName")) null else JsonBody.requireString(json, "streamName")
        if (requested != null && !CameraInput.isValidStreamName(requested)) {
            throw BadRequest("Invalid stream name")
        }
        state.defaultStreamName = requested

        synchronized(state.streamPrefs) {
            state.streamPrefs.edit { putString("default_stream", requested) }
        }
        addLog("Default stream set: $requested")

        Responses.success("Default stream set", "defaultStream" to requested)
    }

    fun handleGetDefault(): Response {
        val defaultStream = synchronized(state.streamPrefs) {
            state.streamPrefs.getString("default_stream", null)
        }
        val response = JSONObject().apply {
            put("defaultStream", defaultStream ?: JSONObject.NULL)
        }
        return Responses.json(Response.Status.OK, response)
    }
}
