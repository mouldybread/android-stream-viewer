package com.tpn.streamviewer.server

import android.util.Log
import androidx.core.content.edit
import com.tpn.streamviewer.CameraConfig
import com.tpn.streamviewer.security.Redact
import com.tpn.streamviewer.security.UrlCheck
import com.tpn.streamviewer.security.UrlPolicy
import fi.iki.elonen.NanoHTTPD.IHTTPSession
import fi.iki.elonen.NanoHTTPD.Response
import org.json.JSONException
import org.json.JSONObject
import java.util.Locale
import java.util.UUID

/** go2rtc server URL, discovery and scan routes. Moved from AndroidWebServer. */
internal class DiscoveryHandlers(
    private val state: ServerState,
    private val log: LogBuffer,
    private val urlPolicy: UrlPolicy,
    private val getCameras: () -> List<CameraConfig>,
    private val saveCameras: (List<CameraConfig>) -> Unit
) {
    private val tag = "AndroidWebServer"

    private fun addLog(message: String) = log.add(message)

    fun handleSaveServerUrl(session: IHTTPSession): Response {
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

            if (!json.has("url")) {
                return Responses.error(Response.Status.BAD_REQUEST, "Missing required field 'url'")
            }

            val url = when (val check = urlPolicy.check(json.getString("url"))) {
                is UrlCheck.Ok -> check.url
                is UrlCheck.Rejected -> return Responses.error(Response.Status.BAD_REQUEST, check.reason)
            }
            state.go2rtcServerUrl = url

            synchronized(state.appPrefs) {
                state.appPrefs.edit { putString("go2rtc_server_url", url) }
            }

            addLog("go2rtc server URL saved: ${Redact.url(url)}")
            Responses.json(Response.Status.OK, JSONObject().put("success", true))
        } catch (e: Exception) {
            Log.e(tag, "Error saving server URL", e)
            addLog("Save server URL error: ${e.message}")
            Responses.error(Response.Status.INTERNAL_ERROR, "Internal error")
        }
    }

    fun handleScanCameras(): Response {
        return try {
            val currentServerUrl = state.go2rtcServerUrl
            if (currentServerUrl.isEmpty()) {
                addLog("Scan failed: No go2rtc server configured")
                return Responses.json(
                    Response.Status.BAD_REQUEST,
                    JSONObject().put("success", false).put("message", "No go2rtc server configured")
                )
            }

            addLog("Scanning cameras from: ${Redact.url(currentServerUrl)}")

            val result = Go2rtcClient.fetchStreamNames(currentServerUrl)
            if (result.code == 200) {
                val existingCameras = getCameras()
                val newCameras = mutableListOf<CameraConfig>()
                var order = existingCameras.size

                for (streamName in result.names) {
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
                    saveCameras(existingCameras + newCameras)
                    addLog("Imported ${newCameras.size} new cameras")
                    Responses.json(
                        Response.Status.OK,
                        JSONObject()
                            .put("success", true)
                            .put("message", "Imported ${newCameras.size} cameras")
                            .put("count", newCameras.size)
                    )
                } else {
                    addLog("No new cameras found")
                    Responses.json(
                        Response.Status.OK,
                        JSONObject()
                            .put("success", true)
                            .put("message", "No new cameras found")
                            .put("count", 0)
                    )
                }
            } else {
                addLog("Scan failed: HTTP ${result.code}")
                Responses.json(
                    Response.Status.INTERNAL_ERROR,
                    JSONObject()
                        .put("success", false)
                        .put("message", "Failed to connect to go2rtc server (HTTP ${result.code})")
                )
            }
        } catch (e: Exception) {
            Log.e(tag, "Error scanning cameras", e)
            addLog("Scan error: ${e.message}")
            Responses.json(
                Response.Status.INTERNAL_ERROR,
                JSONObject().put("success", false).put("message", "Could not read cameras from the go2rtc server")
            )
        }
    }

    fun handleDiscoverCameras(session: IHTTPSession): Response {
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

            if (!json.has("serverUrl")) {
                return Responses.error(Response.Status.BAD_REQUEST, "Missing serverUrl")
            }

            val serverUrl = when (val check = urlPolicy.check(json.getString("serverUrl"))) {
                is UrlCheck.Ok -> check.url
                is UrlCheck.Rejected -> return Responses.error(Response.Status.BAD_REQUEST, check.reason)
            }
            state.go2rtcServerUrl = serverUrl

            synchronized(state.appPrefs) {
                state.appPrefs.edit { putString("go2rtc_server_url", serverUrl) }
            }

            addLog("Discovering cameras from: ${Redact.url(serverUrl)}")

            val result = Go2rtcClient.fetchStreamNames(serverUrl)
            addLog("Discovery response code: ${result.code}")

            if (result.code == 200) {
                addLog("Discovered ${result.names.size} streams from go2rtc")
                Responses.json(Response.Status.OK, Go2rtcClient.namesOnlyJson(result.names))
            } else {
                addLog("Discovery failed with code: ${result.code}")
                Responses.error(
                    Response.Status.INTERNAL_ERROR,
                    "Failed to discover cameras: HTTP ${result.code}"
                )
            }
        } catch (e: Exception) {
            Log.e(tag, "Error discovering cameras", e)
            addLog("Discovery error: ${e.message}")
            Responses.error(Response.Status.INTERNAL_ERROR, "Could not read cameras from the go2rtc server")
        }
    }
}
