package com.tpn.streamviewer.server

import android.util.Log
import androidx.core.content.edit
import com.tpn.streamviewer.security.CameraInput
import com.tpn.streamviewer.security.Redact
import com.tpn.streamviewer.security.UrlCheck
import com.tpn.streamviewer.security.UrlPolicy
import fi.iki.elonen.NanoHTTPD.IHTTPSession
import fi.iki.elonen.NanoHTTPD.Response
import fi.iki.elonen.NanoHTTPD.newFixedLengthResponse
import org.json.JSONException
import org.json.JSONObject

/** Stream config, playback status and default-stream routes. Moved from AndroidWebServer. */
internal class StreamHandlers(
    private val state: ServerState,
    private val log: LogBuffer,
    private val urlPolicy: UrlPolicy,
    private val onStreamConfig: (String, String, String) -> Unit
) {
    private val tag = "AndroidWebServer"

    private fun addLog(message: String) = log.add(message)

    fun handleStreamConfig(session: IHTTPSession): Response {
        return try {
            val postData = extractPostData(session)
            if (postData.isNullOrBlank()) {
                return Responses.error(Response.Status.BAD_REQUEST, "Missing request body")
            }

            val json = try {
                JSONObject(postData)
            } catch (je: JSONException) {
                return Responses.error(Response.Status.BAD_REQUEST, "Invalid JSON")
            }

            if (!json.has("go2rtcUrl") || !json.has("streamName")) {
                return Responses.error(Response.Status.BAD_REQUEST, "Missing go2rtcUrl or streamName")
            }

            val go2rtcUrl = when (val check = urlPolicy.check(json.getString("go2rtcUrl"))) {
                is UrlCheck.Ok -> check.url
                is UrlCheck.Rejected -> return Responses.error(Response.Status.BAD_REQUEST, check.reason)
            }
            val streamName = json.getString("streamName")
            if (!CameraInput.isValidStreamName(streamName)) {
                return Responses.error(Response.Status.BAD_REQUEST, "Invalid stream name")
            }
            val protocol = json.optString("protocol", "mse")
            if (!CameraInput.isValidProtocol(protocol)) {
                return Responses.error(Response.Status.BAD_REQUEST, "Invalid protocol")
            }

            state.go2rtcServerUrl = go2rtcUrl
            state.currentStreamName = streamName
            state.currentProtocol = protocol

            addLog("Playing: $streamName from ${Redact.url(go2rtcUrl)} (protocol: $protocol)")
            onStreamConfig(go2rtcUrl, streamName, protocol)

            Responses.json(Response.Status.OK, JSONObject().put("success", true))
        } catch (e: Exception) {
            Log.e(tag, "Error configuring stream", e)
            addLog("Config error: ${e.message}")
            Responses.error(Response.Status.INTERNAL_ERROR, "Internal error")
        }
    }

    fun handleGetStatus(): Response {
        val status = JSONObject().apply {
            put("playing", state.currentStreamName != null)
            put("streamName", state.currentStreamName ?: JSONObject.NULL)
            put("protocol", state.currentProtocol ?: JSONObject.NULL)
            put("tourActive", state.tourRunning)
            put("go2rtcUrl", Redact.url(state.go2rtcServerUrl))
            put("defaultStream", state.defaultStreamName ?: JSONObject.NULL)
        }
        addLog("Status requested: ${if (state.currentStreamName != null) "Playing ${state.currentStreamName}" else "Idle"}")
        return newFixedLengthResponse(Response.Status.OK, "application/json", status.toString())
    }

    fun handleSetDefault(session: IHTTPSession): Response {
        return try {
            val postData = extractPostData(session)
            if (postData.isNullOrBlank()) {
                return Responses.error(Response.Status.BAD_REQUEST, "Missing request body")
            }

            val json = try {
                JSONObject(postData)
            } catch (je: JSONException) {
                return Responses.error(Response.Status.BAD_REQUEST, "Invalid JSON")
            }

            val requested = if (json.has("streamName") && !json.isNull("streamName")) {
                json.getString("streamName")
            } else {
                null
            }
            if (requested != null && !CameraInput.isValidStreamName(requested)) {
                return Responses.error(Response.Status.BAD_REQUEST, "Invalid stream name")
            }
            state.defaultStreamName = requested

            synchronized(state.streamPrefs) {
                state.streamPrefs.edit { putString("default_stream", state.defaultStreamName) }
            }

            addLog("Default stream set: ${state.defaultStreamName}")

            val response = JSONObject().apply {
                put("success", true)
                put("defaultStream", state.defaultStreamName ?: JSONObject.NULL)
            }

            Responses.json(Response.Status.OK, response)
        } catch (e: Exception) {
            Log.e(tag, "Error setting default", e)
            addLog("Set default error: ${e.message}")
            Responses.error(Response.Status.INTERNAL_ERROR, "Internal error")
        }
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
