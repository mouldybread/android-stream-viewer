package com.tpn.streamviewer.server

import android.util.Log
import androidx.core.content.edit
import com.tpn.streamviewer.CameraConfig
import com.tpn.streamviewer.security.Redact
import com.tpn.streamviewer.security.UrlCheck
import com.tpn.streamviewer.security.UrlPolicy
import fi.iki.elonen.NanoHTTPD.IHTTPSession
import fi.iki.elonen.NanoHTTPD.Response
import org.json.JSONObject
import java.util.Locale
import java.util.UUID

/** go2rtc server URL, discovery and scan routes. */
internal class DiscoveryHandlers(
    private val state: ServerState,
    private val log: LogBuffer,
    private val urlPolicy: UrlPolicy,
    private val getCameras: () -> List<CameraConfig>,
    private val saveCameras: (List<CameraConfig>) -> Unit
) {
    private val tag = "AndroidWebServer"

    private fun addLog(message: String) = log.add(message)

    private fun saveUrl(url: String) {
        state.go2rtcServerUrl = url
        synchronized(state.appPrefs) {
            state.appPrefs.edit { putString("go2rtc_server_url", url) }
        }
    }

    fun handleSaveServerUrl(session: IHTTPSession): Response = guarded(log, tag, "Save server URL") {
        val json = JsonBody.parseObject(extractPostData(session))
        val raw = JsonBody.requireString(json, "url")
        val url = when (val check = urlPolicy.check(raw)) {
            is UrlCheck.Ok -> check.url
            is UrlCheck.Rejected -> throw BadRequest(check.reason)
        }
        saveUrl(url)
        addLog("go2rtc server URL saved: ${Redact.url(url)}")
        Responses.success("Server URL saved")
    }

    fun handleScanCameras(): Response {
        return try {
            val currentServerUrl = state.go2rtcServerUrl
            if (currentServerUrl.isEmpty()) {
                addLog("Scan failed: No go2rtc server configured")
                return Responses.error(Response.Status.BAD_REQUEST, "No go2rtc server configured")
            }

            addLog("Scanning cameras from: ${Redact.url(currentServerUrl)}")

            val result = Go2rtcClient.fetchStreamNames(currentServerUrl)
            if (result.code != 200) {
                addLog("Scan failed: HTTP ${result.code}")
                return Responses.error(
                    Response.Status.INTERNAL_ERROR,
                    "Failed to connect to go2rtc server (HTTP ${result.code})"
                )
            }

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
            } else {
                addLog("No new cameras found")
            }
            Responses.success(
                if (newCameras.isNotEmpty()) "Imported ${newCameras.size} cameras" else "No new cameras found",
                "count" to newCameras.size
            )
        } catch (e: ApiError) {
            Responses.error(e.status, e.message ?: "Request failed")
        } catch (e: Exception) {
            Log.e(tag, "Error scanning cameras", e)
            addLog("Scan error: ${e.message}")
            Responses.error(Response.Status.INTERNAL_ERROR, "Could not read cameras from the go2rtc server")
        }
    }

    fun handleDiscoverCameras(session: IHTTPSession): Response = guarded(log, tag, "Discovery") {
        val json = JsonBody.parseObject(extractPostData(session))
        val raw = JsonBody.requireString(json, "serverUrl")
        val serverUrl = when (val check = urlPolicy.check(raw)) {
            is UrlCheck.Ok -> check.url
            is UrlCheck.Rejected -> throw BadRequest(check.reason)
        }
        saveUrl(serverUrl)
        addLog("Discovering cameras from: ${Redact.url(serverUrl)}")

        val result = Go2rtcClient.fetchStreamNames(serverUrl)
        addLog("Discovery response code: ${result.code}")
        if (result.code != 200) {
            addLog("Discovery failed with code: ${result.code}")
            Responses.error(
                Response.Status.INTERNAL_ERROR,
                "Failed to discover cameras: HTTP ${result.code}"
            )
        } else {
            addLog("Discovered ${result.names.size} streams from go2rtc")
            Responses.json(Response.Status.OK, Go2rtcClient.namesOnlyJson(result.names))
        }
    }
}
