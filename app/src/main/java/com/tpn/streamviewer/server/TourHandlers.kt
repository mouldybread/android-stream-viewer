package com.tpn.streamviewer.server

import android.util.Log
import com.tpn.streamviewer.CameraConfig
import fi.iki.elonen.NanoHTTPD.IHTTPSession
import fi.iki.elonen.NanoHTTPD.Response
import fi.iki.elonen.NanoHTTPD.newFixedLengthResponse
import org.json.JSONException
import org.json.JSONObject

/** Tour start, stop and status routes. Moved from AndroidWebServer. */
internal class TourHandlers(
    private val state: ServerState,
    private val log: LogBuffer,
    private val getCameras: () -> List<CameraConfig>,
    private val onTourStart: (List<CameraConfig>, Int) -> Unit,
    private val onTourStop: () -> Unit
) {
    private val tag = "AndroidWebServer"

    private fun addLog(message: String) = log.add(message)

    fun handleTourStart(session: IHTTPSession): Response {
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

            val duration = json.optInt("duration", 10).coerceIn(MIN_DURATION_SECONDS, MAX_DURATION_SECONDS)
            val cameras = getCameras().filter { it.enabled }

            if (cameras.isEmpty()) {
                addLog("Tour start failed: No enabled cameras")
                return Responses.error(Response.Status.BAD_REQUEST, "No enabled cameras")
            }

            state.tourRunning = true
            addLog("Tour started: ${cameras.size} cameras, ${duration}s each")
            onTourStart(cameras, duration)

            Responses.json(
                Response.Status.OK,
                JSONObject().put("success", true).put("cameraCount", cameras.size)
            )
        } catch (e: Exception) {
            Log.e(tag, "Error starting tour", e)
            addLog("Tour start error: ${e.message}")
            Responses.error(Response.Status.INTERNAL_ERROR, "Internal error")
        }
    }

    fun handleTourStop(): Response {
        return try {
            state.tourRunning = false
            state.currentStreamName = null
            state.currentProtocol = null
            addLog("Tour stopped")
            onTourStop()
            Responses.json(Response.Status.OK, JSONObject().put("success", true))
        } catch (e: Exception) {
            Log.e(tag, "Error stopping tour", e)
            addLog("Tour stop error: ${e.message}")
            Responses.error(Response.Status.INTERNAL_ERROR, "Internal error")
        }
    }

    fun handleGetTourStatus(): Response {
        val cameras = getCameras().filter { it.enabled }
        val status = JSONObject().apply {
            put("active", state.tourRunning)
            put("cameraCount", cameras.size)
            put("currentStream", state.currentStreamName ?: JSONObject.NULL)
        }
        addLog("Tour status: ${if (state.tourRunning) "active" else "inactive"}")
        return newFixedLengthResponse(Response.Status.OK, "application/json", status.toString())
    }

    companion object {
        private const val MIN_DURATION_SECONDS = 1
        private const val MAX_DURATION_SECONDS = 3600
    }
}
