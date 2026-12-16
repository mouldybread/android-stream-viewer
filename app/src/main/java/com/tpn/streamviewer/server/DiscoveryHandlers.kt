package com.tpn.streamviewer.server

import android.util.Log
import androidx.core.content.edit
import com.tpn.streamviewer.CameraConfig
import com.tpn.streamviewer.data.CameraRepository
import com.tpn.streamviewer.security.CameraInput
import com.tpn.streamviewer.security.Redact
import com.tpn.streamviewer.security.SourceCheck
import com.tpn.streamviewer.security.StreamSource
import com.tpn.streamviewer.security.UrlCheck
import com.tpn.streamviewer.security.UrlPolicy
import fi.iki.elonen.NanoHTTPD.IHTTPSession
import fi.iki.elonen.NanoHTTPD.Response
import org.json.JSONObject
import java.io.IOException
import java.util.Locale
import java.util.UUID

/** go2rtc server URL, discovery and scan routes. */
internal class DiscoveryHandlers(
    private val state: ServerState,
    private val log: LogBuffer,
    private val urlPolicy: UrlPolicy,
    private val cameras: CameraRepository
) {
    private val tag = "AndroidWebServer"

    private fun addLog(message: String) = log.add(message)

    private fun saveUrl(url: String) {
        state.go2rtcServerUrl = url
        // Written before the request is answered: an asynchronous write is lost when the system
        // kills the process right after (the launch intent and the tour read this file on a start).
        synchronized(state.appPrefs) {
            state.appPrefs.edit(commit = true) { putString("go2rtc_server_url", url) }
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

            // The network call is done; the read-modify-write below holds the camera lock.
            val added = cameras.update { existing ->
                var order = existing.size
                var count = 0
                for (streamName in result.names) {
                    if (existing.none { it.streamName == streamName }) {
                        existing.add(
                            CameraConfig(
                                id = UUID.randomUUID().toString(),
                                name = streamName.uppercase(Locale.ROOT),
                                streamName = streamName,
                                enabled = true,
                                protocol = DEFAULT_PROTOCOL,
                                order = order++
                            )
                        )
                        count++
                    }
                }
                count
            }

            addLog(if (added > 0) "Imported $added new cameras" else "No new cameras found")
            Responses.success(
                if (added > 0) "Imported $added cameras" else "No new cameras found",
                "count" to added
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

    /**
     * Creates a stream on the saved go2rtc server from a source URL and adds a camera for it.
     * The source can carry camera credentials, so it is never saved, logged or returned: it goes
     * to go2rtc and nowhere else.
     */
    fun handleAddStream(session: IHTTPSession): Response = guarded(log, tag, "Add stream") {
        val json = JsonBody.parseObject(extractPostData(session))
        val name = JsonBody.requireString(json, "name")
        val streamName = JsonBody.requireString(json, "streamName")
        val rawSource = JsonBody.requireString(json, "source")
        val protocol = JsonBody.optString(json, "protocol", DEFAULT_PROTOCOL)

        val id = UUID.randomUUID().toString()
        val problem = CameraInput.validate(id, name, streamName)
        if (problem != null) throw BadRequest(problem)
        if (!StreamSource.isValidNewStreamName(streamName)) {
            throw BadRequest("Stream name may only use letters, digits, '_', '-' and '.' (up to 64)")
        }
        if (!CameraInput.isValidProtocol(protocol)) throw BadRequest("Invalid protocol")
        val source = when (val check = StreamSource.check(rawSource)) {
            is SourceCheck.Ok -> check.source
            is SourceCheck.Rejected -> throw BadRequest(check.reason)
        }

        val saved = state.go2rtcServerUrl
        if (saved.isEmpty()) throw BadRequest("No go2rtc server configured")
        val serverUrl = when (val check = urlPolicy.check(saved)) {
            is UrlCheck.Ok -> check.url
            is UrlCheck.Rejected -> throw BadRequest(check.reason)
        }

        try {
            val existing = Go2rtcClient.fetchStreamNames(serverUrl)
            if (existing.code != 200) {
                addLog("Add stream failed: go2rtc answered HTTP ${existing.code}")
                return@guarded Responses.error(
                    Response.Status.INTERNAL_ERROR,
                    "Failed to connect to go2rtc server (HTTP ${existing.code})"
                )
            }
            if (streamName in existing.names) throw BadRequest("go2rtc already has a stream with this name")
            val code = Go2rtcClient.putStream(serverUrl, streamName, source)
            if (code != 200) {
                addLog("Add stream failed: go2rtc answered HTTP $code")
                return@guarded Responses.error(
                    Response.Status.INTERNAL_ERROR,
                    "go2rtc did not accept the stream (HTTP $code)"
                )
            }
        } catch (e: IOException) {
            addLog("Add stream failed: ${e.javaClass.simpleName}")
            return@guarded Responses.error(Response.Status.INTERNAL_ERROR, "Could not reach the go2rtc server")
        }

        val added = cameras.update { list ->
            val isNew = list.none { it.streamName == streamName }
            if (isNew) {
                list.add(
                    CameraConfig(
                        id = id,
                        name = name,
                        streamName = streamName,
                        enabled = true,
                        protocol = protocol.lowercase(Locale.ROOT),
                        order = list.size
                    )
                )
            }
            isNew
        }
        addLog("Added stream $streamName to go2rtc" + if (added) " and to the camera list" else "")
        Responses.success("Stream added", "id" to id, "streamName" to streamName, "cameraAdded" to added)
    }

    private companion object {
        /** The protocol of a camera that is added without one. */
        const val DEFAULT_PROTOCOL = "webrtc"
    }
}
