package com.tpn.streamviewer.server

import com.tpn.streamviewer.data.CameraRepository
import fi.iki.elonen.NanoHTTPD.IHTTPSession
import fi.iki.elonen.NanoHTTPD.Response
import fi.iki.elonen.NanoHTTPD.newFixedLengthResponse
import org.json.JSONObject

/** Tour start, stop and status routes. The tour itself lives in the screen. */
internal class TourHandlers(
    private val state: ServerState,
    private val log: LogBuffer,
    private val cameras: CameraRepository,
    private val onTourStart: (List<com.tpn.streamviewer.CameraConfig>, Int) -> Boolean,
    private val onTourStop: () -> Unit
) {
    private val tag = "AndroidWebServer"

    private fun addLog(message: String) = log.add(message)

    /** 200 when the tour started, 202 when the screen is not open and the start is kept. */
    fun handleTourStart(session: IHTTPSession): Response = guarded(log, tag, "Tour start") {
        val text = extractPostData(session)
        val json = if (text.isNullOrBlank()) JSONObject() else JsonBody.parseObject(text)
        val duration = JsonBody.optInt(
            json, "duration", DEFAULT_DURATION_SECONDS, MIN_DURATION_SECONDS, MAX_DURATION_SECONDS
        )
        val enabled = cameras.loadCameras().filter { it.enabled }
        if (enabled.isEmpty()) {
            addLog("Tour start failed: No enabled cameras")
            throw BadRequest("No enabled cameras")
        }

        val shown = onTourStart(enabled, duration)
        if (shown) {
            addLog("Tour started: ${enabled.size} cameras, ${duration}s each")
            Responses.success("Tour started", "cameraCount" to enabled.size, "duration" to duration)
        } else {
            addLog("Queued: tour of ${enabled.size} cameras (the screen is not open)")
            Responses.queued(
                "Queued: the Stream Viewer screen is not open. The tour starts when it opens.",
                "cameraCount" to enabled.size,
                "duration" to duration
            )
        }
    }

    /** Stops the tour only. The camera that is playing keeps playing; POST /api/stop stops both. */
    fun handleTourStop(): Response = guarded(log, tag, "Tour stop") {
        addLog("Tour stopped")
        onTourStop()
        Responses.success("Tour stopped", "tourActive" to false)
    }

    fun handleGetTourStatus(): Response {
        val status = JSONObject().apply {
            put("active", state.isTourActive())
            put("cameraCount", cameras.loadCameras().count { it.enabled })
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
