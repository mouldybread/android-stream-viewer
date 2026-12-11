package com.tpn.streamviewer.server

import android.util.Log
import com.tpn.streamviewer.CameraConfig
import com.tpn.streamviewer.security.CameraInput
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
            addLog("Camera names requested: ${cameras.size} cameras")
            newFixedLengthResponse(Response.Status.OK, "text/plain", names)
        } catch (e: Exception) {
            Log.e(tag, "Error getting camera names", e)
            addLog("Camera names error: ${e.message}")
            newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "text/plain", "Internal error")
        }
    }

    fun handleSaveCameras(session: IHTTPSession): Response {
        return try {
            val postData = extractPostData(session)
            if (postData.isNullOrBlank()) {
                return Responses.error(Response.Status.BAD_REQUEST, "Missing request body")
            }

            val jsonArray = try {
                JSONArray(postData)
            } catch (je: JSONException) {
                return Responses.error(Response.Status.BAD_REQUEST, "Invalid JSON array")
            }

            if (jsonArray.length() > MAX_CAMERAS) {
                return Responses.error(Response.Status.BAD_REQUEST, "Too many cameras")
            }

            val cameras = mutableListOf<CameraConfig>()
            for (i in 0 until jsonArray.length()) {
                val obj = jsonArray.optJSONObject(i)
                    ?: return Responses.error(Response.Status.BAD_REQUEST, "Camera $i is not an object")
                val id = if (obj.has("id")) obj.optString("id", "") else UUID.randomUUID().toString()
                val name = obj.optString("name", "")
                val streamName = obj.optString("streamName", "")
                val protocol = obj.optString("protocol", "mse")

                val problem = CameraInput.validate(id, name, streamName)
                if (problem != null) {
                    return Responses.error(Response.Status.BAD_REQUEST, "Camera $i: $problem")
                }
                if (!CameraInput.isValidProtocol(protocol)) {
                    return Responses.error(Response.Status.BAD_REQUEST, "Camera $i: Invalid protocol")
                }

                cameras.add(
                    CameraConfig(
                        id = id,
                        name = name,
                        streamName = streamName,
                        enabled = obj.optBoolean("enabled", true),
                        protocol = protocol,
                        order = obj.optInt("order", i)
                    )
                )
            }

            saveCameras(cameras)
            addLog("Saved ${cameras.size} cameras")

            Responses.json(Response.Status.OK, JSONObject().put("success", true))
        } catch (e: Exception) {
            Log.e(tag, "Error saving cameras", e)
            addLog("Save error: ${e.message}")
            Responses.error(Response.Status.INTERNAL_ERROR, "Internal error")
        }
    }

    fun handleToggleCamera(uri: String): Response {
        return try {
            val parts = uri.split("/")
            if (parts.size < 4) {
                return Responses.error(Response.Status.BAD_REQUEST, "Malformed camera toggle URI")
            }
            val cameraId = parts[3]

            val cameras = getCameras().toMutableList()
            val camera = cameras.find { it.id == cameraId }

            if (camera == null) {
                addLog("Toggle failed: camera not found")
                return Responses.error(Response.Status.NOT_FOUND, "Camera not found")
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

            Responses.json(Response.Status.OK, response)
        } catch (e: Exception) {
            Log.e(tag, "Error toggling camera", e)
            addLog("Toggle error: ${e.message}")
            Responses.error(Response.Status.INTERNAL_ERROR, "Internal error")
        }
    }

    companion object {
        private const val MAX_CAMERAS = 200
    }
}
