package com.tpn.streamviewer.server

import android.util.Log
import androidx.core.content.edit
import com.tpn.streamviewer.CameraConfig
import fi.iki.elonen.NanoHTTPD.IHTTPSession
import fi.iki.elonen.NanoHTTPD.Response
import fi.iki.elonen.NanoHTTPD.newFixedLengthResponse
import org.json.JSONException
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.UUID

/** go2rtc server URL, discovery and scan routes. Moved from AndroidWebServer. */
internal class DiscoveryHandlers(
    private val state: ServerState,
    private val log: LogBuffer,
    private val getCameras: () -> List<CameraConfig>,
    private val saveCameras: (List<CameraConfig>) -> Unit
) {
    private val tag = "AndroidWebServer"

    private fun addLog(message: String) = log.add(message)

    fun handleSaveServerUrl(session: IHTTPSession): Response {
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

            if (!json.has("url")) {
                return newFixedLengthResponse(
                    Response.Status.BAD_REQUEST,
                    "application/json",
                    JSONObject().put("error", "Missing required field 'url'").toString()
                )
            }

            val url = json.getString("url").trim().trimEnd('/')
            state.go2rtcServerUrl = url

            synchronized(state.appPrefs) {
                state.appPrefs.edit { putString("go2rtc_server_url", url) }
            }

            addLog("go2rtc server URL saved: $url")
            newFixedLengthResponse(
                Response.Status.OK,
                "application/json",
                JSONObject().put("success", true).toString()
            )
        } catch (e: Exception) {
            Log.e(tag, "Error saving server URL", e)
            addLog("Save server URL error: ${e.message}")
            newFixedLengthResponse(
                Response.Status.INTERNAL_ERROR,
                "application/json",
                JSONObject().put("error", e.message).toString()
            )
        }
    }

    fun handleScanCameras(): Response {
        return try {
            val currentServerUrl = state.go2rtcServerUrl
            if (currentServerUrl.isEmpty()) {
                addLog("Scan failed: No go2rtc server configured")
                return newFixedLengthResponse(
                    Response.Status.BAD_REQUEST,
                    "application/json",
                    JSONObject().put("success", false).put("message", "No go2rtc server configured").toString()
                )
            }

            addLog("Scanning cameras from: $currentServerUrl")

            val streamsUrl = "$currentServerUrl/api/streams"
            val connection = (URL(streamsUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 5000
                readTimeout = 5000
                instanceFollowRedirects = true
            }

            val responseCode = connection.responseCode
            if (responseCode == 200) {
                val response = connection.inputStream.bufferedReader().use { it.readText() }
                val streamsJson = JSONObject(response)

                val newCameras = mutableListOf<CameraConfig>()
                val existingCameras = getCameras()
                var order = existingCameras.size

                val keys = streamsJson.keys()
                while (keys.hasNext()) {
                    val streamName = keys.next()
                    if (existingCameras.none { it.streamName == streamName }) {
                        newCameras.add(
                            CameraConfig(
                                id = UUID.randomUUID().toString(),
                                name = streamName.uppercase(Locale.ROOT),
                                streamName = streamName,
                                enabled = true,
                                protocol = "mse",
                                order = order++
                            )
                        )
                    }
                }

                if (newCameras.isNotEmpty()) {
                    val allCameras = existingCameras + newCameras
                    saveCameras(allCameras)
                    addLog("Imported ${newCameras.size} new cameras")

                    newFixedLengthResponse(
                        Response.Status.OK,
                        "application/json",
                        JSONObject()
                            .put("success", true)
                            .put("message", "Imported ${newCameras.size} cameras")
                            .put("count", newCameras.size)
                            .toString()
                    )
                } else {
                    addLog("No new cameras found")
                    newFixedLengthResponse(
                        Response.Status.OK,
                        "application/json",
                        JSONObject()
                            .put("success", true)
                            .put("message", "No new cameras found")
                            .put("count", 0)
                            .toString()
                    )
                }
            } else {
                addLog("Scan failed: HTTP $responseCode")
                newFixedLengthResponse(
                    Response.Status.INTERNAL_ERROR,
                    "application/json",
                    JSONObject()
                        .put("success", false)
                        .put("message", "Failed to connect to go2rtc server (HTTP $responseCode)")
                        .toString()
                )
            }
        } catch (e: Exception) {
            Log.e(tag, "Error scanning cameras", e)
            addLog("Scan error: ${e.message}")
            newFixedLengthResponse(
                Response.Status.INTERNAL_ERROR,
                "application/json",
                JSONObject().put("success", false).put("message", "Error: ${e.message}").toString()
            )
        }
    }

    fun handleDiscoverCameras(session: IHTTPSession): Response {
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

            if (!json.has("serverUrl")) {
                return newFixedLengthResponse(
                    Response.Status.BAD_REQUEST,
                    "application/json",
                    JSONObject().put("error", "Missing serverUrl").toString()
                )
            }

            val serverUrl = json.getString("serverUrl").trim().trimEnd('/')
            state.go2rtcServerUrl = serverUrl

            synchronized(state.appPrefs) {
                state.appPrefs.edit { putString("go2rtc_server_url", serverUrl) }
            }

            addLog("Discovering cameras from: $serverUrl")

            val url = URL("$serverUrl/api/streams")
            val connection = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 5000
                readTimeout = 5000
                instanceFollowRedirects = true
            }

            val responseCode = connection.responseCode
            addLog("Discovery response code: $responseCode")

            if (responseCode == 200) {
                val response = connection.inputStream.bufferedReader().use { it.readText() }
                addLog("Discovered streams from go2rtc")
                newFixedLengthResponse(Response.Status.OK, "application/json", response)
            } else {
                addLog("Discovery failed with code: $responseCode")
                newFixedLengthResponse(
                    Response.Status.INTERNAL_ERROR,
                    "application/json",
                    JSONObject().put("error", "Failed to discover cameras: HTTP $responseCode").toString()
                )
            }
        } catch (e: Exception) {
            Log.e(tag, "Error discovering cameras", e)
            addLog("Discovery error: ${e.message}")
            newFixedLengthResponse(
                Response.Status.INTERNAL_ERROR,
                "application/json",
                JSONObject().put("error", e.message).toString()
            )
        }
    }
}
