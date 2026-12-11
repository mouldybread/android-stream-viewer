package com.tpn.streamviewer.server

import com.tpn.streamviewer.CameraConfig
import com.tpn.streamviewer.data.CameraRepository
import com.tpn.streamviewer.security.CameraInput
import fi.iki.elonen.NanoHTTPD.IHTTPSession
import fi.iki.elonen.NanoHTTPD.Response
import fi.iki.elonen.NanoHTTPD.newFixedLengthResponse
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Camera list routes. */
internal class CameraHandlers(
    private val log: LogBuffer,
    private val cameras: CameraRepository
) {
    private val tag = "AndroidWebServer"

    private fun addLog(message: String) = log.add(message)

    fun handleGetCameras(): Response = guarded(log, tag, "Camera list") {
        val jsonArray = JSONArray()
        cameras.loadCameras().forEach { cam ->
            jsonArray.put(JSONObject().apply {
                put("id", cam.id)
                put("name", cam.name)
                put("streamName", cam.streamName)
                put("enabled", cam.enabled)
                put("protocol", cam.protocol)
                put("order", cam.order)
            })
        }
        newFixedLengthResponse(Response.Status.OK, "application/json", jsonArray.toString())
    }

    fun handleGetCameraNames(): Response = guarded(log, tag, "Camera names") {
        val names = CameraNames.join(cameras.loadCameras().map { it.name })
        newFixedLengthResponse(Response.Status.OK, "text/plain", names)
    }

    fun handleSaveCameras(session: IHTTPSession): Response = guarded(log, tag, "Save cameras") {
        val array = JsonBody.parseArray(extractPostData(session))
        if (array.length() > MAX_CAMERAS) throw BadRequest("Too many cameras")

        val parsed = (0 until array.length()).map { i -> parseCamera(array, i) }
        cameras.saveCameras(parsed)
        addLog("Saved ${parsed.size} cameras")
        Responses.success("Saved ${parsed.size} cameras", "count" to parsed.size)
    }

    fun handleToggleCamera(cameraId: String): Response = guarded(log, tag, "Toggle camera") {
        if (!CameraInput.isValidId(cameraId)) throw BadRequest("Invalid camera id")

        // Read, flip and write under one lock, so two toggles or a scan cannot overwrite each other.
        val camera = cameras.update { list ->
            val found = list.find { it.id == cameraId } ?: throw NotFound("Camera not found")
            found.enabled = !found.enabled
            found.copy()
        }
        addLog("Toggled camera ${camera.name}: ${if (camera.enabled) "enabled" else "disabled"}")

        Responses.success(
            "Camera ${if (camera.enabled) "enabled" else "disabled"}",
            "cameraId" to cameraId,
            "cameraName" to camera.name,
            "enabled" to camera.enabled
        )
    }

    private fun parseCamera(array: JSONArray, index: Int): CameraConfig {
        val obj = array.optJSONObject(index) ?: throw BadRequest("Camera $index is not an object")
        try {
            val id = JsonBody.optString(obj, "id", UUID.randomUUID().toString())
            val name = JsonBody.requireString(obj, "name")
            val streamName = JsonBody.requireString(obj, "streamName")
            val protocol = JsonBody.optString(obj, "protocol", "mse")

            val problem = CameraInput.validate(id, name, streamName)
            if (problem != null) throw BadRequest(problem)
            if (!CameraInput.isValidProtocol(protocol)) throw BadRequest("Invalid protocol")

            return CameraConfig(
                id = id,
                name = name,
                streamName = streamName,
                enabled = JsonBody.optBoolean(obj, "enabled", true),
                protocol = protocol,
                order = JsonBody.optInt(obj, "order", index, -1_000_000, 1_000_000)
            )
        } catch (e: BadRequest) {
            throw BadRequest("Camera $index: ${e.message}")
        }
    }

    companion object {
        private const val MAX_CAMERAS = 200
    }
}
