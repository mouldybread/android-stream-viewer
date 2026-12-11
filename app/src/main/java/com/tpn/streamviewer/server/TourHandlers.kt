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

            val duration = json.optInt("duration", 10)
            val cameras = getCameras().filter { it.enabled }

            if (cameras.isEmpty()) {
                addLog("Tour start failed: No enabled cameras")
                return newFixedLengthResponse(
                    Response.Status.BAD_REQUEST,
                    "application/json",
                    JSONObject().put("error", "No enabled cameras").toString()
                )
            }

            state.tourRunning = true
            addLog("Tour started: ${cameras.size} cameras, ${duration}s each")
            onTourStart(cameras, duration)

            newFixedLengthResponse(
                Response.Status.OK,
                "application/json",
                JSONObject().put("success", true).put("cameraCount", cameras.size).toString()
            )
        } catch (e: Exception) {
            Log.e(tag, "Error starting tour", e)
            addLog("Tour start error: ${e.message}")
            newFixedLengthResponse(
                Response.Status.INTERNAL_ERROR,
                "application/json",
                JSONObject().put("error", e.message).toString()
            )
        }
    }

    fun handleTourStop(): Response {
        return try {
            state.tourRunning = false
            state.currentStreamName = null
            state.currentProtocol = null
            addLog("Tour stopped")
            onTourStop()
            newFixedLengthResponse(
                Response.Status.OK,
                "application/json",
                JSONObject().put("success", true).toString()
            )
        } catch (e: Exception) {
            Log.e(tag, "Error stopping tour", e)
            addLog("Tour stop error: ${e.message}")
            newFixedLengthResponse(
                Response.Status.INTERNAL_ERROR,
                "application/json",
                JSONObject().put("error", e.message).toString()
            )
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
}
