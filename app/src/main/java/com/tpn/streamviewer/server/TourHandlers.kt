package com.tpn.streamviewer.server

import com.tpn.streamviewer.CameraConfig
import fi.iki.elonen.NanoHTTPD.IHTTPSession
import fi.iki.elonen.NanoHTTPD.Response
import fi.iki.elonen.NanoHTTPD.newFixedLengthResponse
import org.json.JSONObject

/** Tour start, stop and status routes. */
internal class TourHandlers(
    private val state: ServerState,
    private val log: LogBuffer,
    private val getCameras: () -> List<CameraConfig>,
    private val onTourStart: (List<CameraConfig>, Int) -> Unit,
    private val onTourStop: () -> Unit
) {
    private val tag = "AndroidWebServer"

    private fun addLog(message: String) = log.add(message)

    fun handleTourStart(session: IHTTPSession): Response = guarded(log, tag, "Tour start") {
        val text = extractPostData(session)
        val json = if (text.isNullOrBlank()) JSONObject() else JsonBody.parseObject(text)
        val duration = JsonBody.optInt(
            json, "duration", DEFAULT_DURATION_SECONDS, MIN_DURATION_SECONDS, MAX_DURATION_SECONDS
        )
        val cameras = getCameras().filter { it.enabled }
        if (cameras.isEmpty()) {
            addLog("Tour start failed: No enabled cameras")
            throw BadRequest("No enabled cameras")
        }

        state.tourRunning = true
        addLog("Tour started: ${cameras.size} cameras, ${duration}s each")
        onTourStart(cameras, duration)

        Responses.success("Tour started", "cameraCount" to cameras.size, "duration" to duration)
    }

    /** Stops the tour only. The camera that is playing keeps playing; POST /api/stop stops both. */
    fun handleTourStop(): Response = guarded(log, tag, "Tour stop") {
        state.tourRunning = false
        addLog("Tour stopped")
        onTourStop()
        Responses.success("Tour stopped", "tourActive" to false)
    }

    fun handleGetTourStatus(): Response {
        val cameras = getCameras().filter { it.enabled }
        val status = JSONObject().apply {
            put("active", state.tourRunning)
            put("cameraCount", cameras.size)
            put("currentStream", state.currentStreamName ?: JSONObject.NULL)
        }
        return newFixedLengthResponse(Response.Status.OK, "application/json", status.toString())
    }

    companion object {
        private const val DEFAULT_DURATION_SECONDS = 10
        private const val MIN_DURATION_SECONDS = 1
        private const val MAX_DURATION_SECONDS = 3600
    }
}
