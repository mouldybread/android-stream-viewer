package com.tpn.streamviewer.server

import android.util.Log
import androidx.core.content.edit
import fi.iki.elonen.NanoHTTPD.IHTTPSession
import fi.iki.elonen.NanoHTTPD.Response
import fi.iki.elonen.NanoHTTPD.newFixedLengthResponse
import org.json.JSONException
import org.json.JSONObject

/** Stream config, playback status and default-stream routes. Moved from AndroidWebServer. */
internal class StreamHandlers(
    private val state: ServerState,
    private val log: LogBuffer,
    private val onStreamConfig: (String, String, String) -> Unit
) {
    private val tag = "AndroidWebServer"

    private fun addLog(message: String) = log.add(message)

    fun handleStreamConfig(session: IHTTPSession): Response {
        return try {
            val postData = extractPostData(session)
            if (postData.isNullOrBlank()) {
                return newFixedLengthResponse(
                    Response.Status.BAD_REQUEST,
                    "application/json",
                    JSONObject().put("error", "Missing request body").toString()
                )
            }

            val json = try {
                JSONObject(postData)
            } catch (je: JSONException) {
                return newFixedLengthResponse(
                    Response.Status.BAD_REQUEST,
                    "application/json",
                    JSONObject().put("error", "Invalid JSON: ${je.message}").toString()
                )
            }

            if (!json.has("go2rtcUrl") || !json.has("streamName")) {
                return newFixedLengthResponse(
                    Response.Status.BAD_REQUEST,
                    "application/json",
                    JSONObject().put("error", "Missing go2rtcUrl or streamName").toString()
                )
            }

            val go2rtcUrl = json.getString("go2rtcUrl")
            val streamName = json.getString("streamName")
            val protocol = json.optString("protocol", "mse")

            state.go2rtcServerUrl = go2rtcUrl
            state.currentStreamName = streamName
            state.currentProtocol = protocol

            addLog("Playing: $streamName from $go2rtcUrl (protocol: $protocol)")
            onStreamConfig(go2rtcUrl, streamName, protocol)

            newFixedLengthResponse(
                Response.Status.OK,
                "application/json",
                JSONObject().put("success", true).toString()
            )
        } catch (e: Exception) {
            Log.e(tag, "Error configuring stream", e)
            addLog("Config error: ${e.message}")
            newFixedLengthResponse(
                Response.Status.INTERNAL_ERROR,
                "application/json",
                JSONObject().put("error", e.message).toString()
            )
        }
    }

    fun handleGetStatus(): Response {
        val status = JSONObject().apply {
            put("playing", state.currentStreamName != null)
            put("streamName", state.currentStreamName ?: JSONObject.NULL)
            put("protocol", state.currentProtocol ?: JSONObject.NULL)
            put("tourActive", state.tourRunning)
            put("go2rtcUrl", state.go2rtcServerUrl)
            put("defaultStream", state.defaultStreamName ?: JSONObject.NULL)
        }
        addLog("Status requested: ${if (state.currentStreamName != null) "Playing ${state.currentStreamName}" else "Idle"}")
        return newFixedLengthResponse(Response.Status.OK, "application/json", status.toString())
    }

    fun handleSetDefault(session: IHTTPSession): Response {
        return try {
            val postData = extractPostData(session)
            if (postData.isNullOrBlank()) {
                return newFixedLengthResponse(
                    Response.Status.BAD_REQUEST,
                    "application/json",
                    JSONObject().put("error", "Missing request body").toString()
                )
            }

            val json = try {
                JSONObject(postData)
            } catch (je: JSONException) {
                return newFixedLengthResponse(
                    Response.Status.BAD_REQUEST,
                    "application/json",
                    JSONObject().put("error", "Invalid JSON: ${je.message}").toString()
                )
            }

            state.defaultStreamName = if (json.has("streamName") && !json.isNull("streamName")) {
                json.getString("streamName")
            } else {
                null
            }

            synchronized(state.streamPrefs) {
                state.streamPrefs.edit { putString("default_stream", state.defaultStreamName) }
            }

            addLog("Default stream set: ${state.defaultStreamName}")

            val response = JSONObject().apply {
                put("success", true)
                put("defaultStream", state.defaultStreamName ?: JSONObject.NULL)
            }

            newFixedLengthResponse(Response.Status.OK, "application/json", response.toString())
        } catch (e: Exception) {
            Log.e(tag, "Error setting default", e)
            addLog("Set default error: ${e.message}")
            newFixedLengthResponse(
                Response.Status.INTERNAL_ERROR,
                "application/json",
                JSONObject().put("error", e.message).toString()
            )
        }
    }

    fun handleGetDefault(): Response {
        val defaultStream = synchronized(state.streamPrefs) {
            state.streamPrefs.getString("default_stream", null)
        }

        val response = JSONObject().apply {
            put("defaultStream", defaultStream ?: JSONObject.NULL)
        }

        return newFixedLengthResponse(Response.Status.OK, "application/json", response.toString())
    }
}
