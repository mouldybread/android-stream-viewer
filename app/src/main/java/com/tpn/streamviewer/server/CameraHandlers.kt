package com.tpn.streamviewer.server

import android.util.Log
import com.tpn.streamviewer.CameraConfig
import fi.iki.elonen.NanoHTTPD.IHTTPSession
import fi.iki.elonen.NanoHTTPD.Response
import fi.iki.elonen.NanoHTTPD.newFixedLengthResponse
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.util.UUID

/** Camera list routes. Moved from AndroidWebServer. */
internal class CameraHandlers(
    private val log: LogBuffer,
    private val getCameras: () -> List<CameraConfig>,
    private val saveCameras: (List<CameraConfig>) -> Unit
) {
    private val tag = "AndroidWebServer"

    private fun addLog(message: String) = log.add(message)

    fun handleGetCameras(): Response {
        val cameras = getCameras()
        val jsonArray = JSONArray()

        cameras.forEach { cam ->
            jsonArray.put(JSONObject().apply {
                put("id", cam.id)
                put("name", cam.name)
                put("streamName", cam.streamName)
                put("enabled", cam.enabled)
                put("protocol", cam.protocol)
                put("order", cam.order)
            })
        }

        addLog("Cameras list requested: ${cameras.size} cameras")
        return newFixedLengthResponse(Response.Status.OK, "application/json", jsonArray.toString())
    }

    fun handleGetCameraNames(): Response {
        return try {
            val cameras = getCameras()
            val names = cameras.joinToString(",") { it.name }
            addLog("Camera names requested: $names")
            newFixedLengthResponse(Response.Status.OK, "text/plain", names)
        } catch (e: Exception) {
            Log.e(tag, "Error getting camera names", e)
            addLog("Camera names error: ${e.message}")
            newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "text/plain", "Error: ${e.message}")
        }
    }

    fun handleSaveCameras(session: IHTTPSession): Response {
        return try {
            val postData = extractPostData(session)
            if (postData.isNullOrBlank()) {
                return newFixedLengthResponse(
                    Response.Status.BAD_REQUEST,
                    "application/json",
                    JSONObject().put("error", "Missing request body").toString()
                )
            }

            val jsonArray = try {
                JSONArray(postData)
            } catch (je: JSONException) {
                return newFixedLengthResponse(
                    Response.Status.BAD_REQUEST,
                    "application/json",
                    JSONObject().put("error", "Invalid JSON array: ${je.message}").toString()
                )
            }

            val cameras = mutableListOf<CameraConfig>()
            for (i in 0 until jsonArray.length()) {
                val obj = jsonArray.getJSONObject(i)
                cameras.add(
                    CameraConfig(
                        id = if (obj.has("id")) obj.getString("id") else UUID.randomUUID().toString(),
                        name = obj.getString("name"),
                        streamName = obj.getString("streamName"),
                        enabled = if (obj.has("enabled")) obj.getBoolean("enabled") else true,
                        protocol = obj.optString("protocol", "mse"),
                        order = obj.optInt("order", i)
                    )
                )
            }

            saveCameras(cameras)
            addLog("Saved ${cameras.size} cameras")

            newFixedLengthResponse(
                Response.Status.OK,
                "application/json",
                JSONObject().put("success", true).toString()
            )
        } catch (e: Exception) {
            Log.e(tag, "Error saving cameras", e)
            addLog("Save error: ${e.message}")
            newFixedLengthResponse(
                Response.Status.INTERNAL_ERROR,
                "application/json",
                JSONObject().put("error", e.message).toString()
            )
        }
    }

    fun handleToggleCamera(uri: String): Response {
        return try {
            val parts = uri.split("/")
            if (parts.size < 4) {
                return newFixedLengthResponse(
                    Response.Status.BAD_REQUEST,
                    "application/json",
                    JSONObject().put("error", "Malformed camera toggle URI").toString()
                )
            }
            val cameraId = parts[3]

            val cameras = getCameras().toMutableList()
            val camera = cameras.find { it.id == cameraId }

            if (camera == null) {
                addLog("Toggle failed: Camera $cameraId not found")
                return newFixedLengthResponse(
                    Response.Status.NOT_FOUND,
                    "application/json",
                    JSONObject().put("error", "Camera not found").toString()
                )
            }

            camera.enabled = !camera.enabled
            saveCameras(cameras)

            addLog("Toggled camera ${camera.name}: ${if (camera.enabled) "enabled" else "disabled"}")

            val response = JSONObject().apply {
                put("success", true)
                put("cameraId", cameraId)
                put("cameraName", camera.name)
                put("enabled", camera.enabled)
            }

            newFixedLengthResponse(Response.Status.OK, "application/json", response.toString())
        } catch (e: Exception) {
            Log.e(tag, "Error toggling camera", e)
            addLog("Toggle error: ${e.message}")
            newFixedLengthResponse(
                Response.Status.INTERNAL_ERROR,
                "application/json",
                JSONObject().put("error", e.message).toString()
            )
        }
    }
}
