package com.tpn.streamviewer

import android.content.Context
import android.util.Log
import com.tpn.streamviewer.server.AssetServer
import com.tpn.streamviewer.server.BurnInHandlers
import com.tpn.streamviewer.server.CameraHandlers
import com.tpn.streamviewer.server.DiscoveryHandlers
import com.tpn.streamviewer.server.LogBuffer
import com.tpn.streamviewer.server.ServerState
import com.tpn.streamviewer.server.StreamHandlers
import com.tpn.streamviewer.server.StreamPage
import com.tpn.streamviewer.server.TourHandlers
import fi.iki.elonen.NanoHTTPD

/**
 * NanoHTTPD shell: routing table and the small public surface MainActivity uses.
 * The route handlers, log buffer, asset server and stream page builder moved to
 * the server package (P0, no behaviour change).
 */
class AndroidWebServer(
    port: Int,
    context: Context,
    onStreamConfig: (String, String, String) -> Unit,
    onTourStart: (List<CameraConfig>, Int) -> Unit,
    onTourStop: () -> Unit,
    getCameras: () -> List<CameraConfig>,
    saveCameras: (List<CameraConfig>) -> Unit
) : NanoHTTPD(port) {

    private val tag = "AndroidWebServer"
    private val logs = LogBuffer(tag)
    private val state = ServerState(context)

    private val cameraHandlers = CameraHandlers(logs, getCameras, saveCameras)
    private val streamHandlers = StreamHandlers(state, logs, onStreamConfig)
    private val tourHandlers = TourHandlers(state, logs, getCameras, onTourStart, onTourStop)
    private val discoveryHandlers = DiscoveryHandlers(state, logs, getCameras, saveCameras)
    private val burnInHandlers = BurnInHandlers(state, logs)
    private val assetServer = AssetServer(context, logs)
    private val streamPage = StreamPage(context, logs)

    init {
        Log.d(tag, "Server initialized on port $port")
        addLog("Server initialized on port $port")

        state.go2rtcServerUrl = synchronized(state.appPrefs) {
            state.appPrefs.getString("go2rtc_server_url", "") ?: ""
        }

        if (state.go2rtcServerUrl.isNotEmpty()) {
            Log.d(tag, "Loaded saved go2rtc URL: ${state.go2rtcServerUrl}")
            addLog("Loaded go2rtc URL: ${state.go2rtcServerUrl}")
        }

        state.defaultStreamName = synchronized(state.streamPrefs) {
            state.streamPrefs.getString("default_stream", null)
        }
    }

    fun getSavedGo2rtcUrl(): String = state.go2rtcServerUrl

    fun updatePlaybackState(streamName: String?, protocol: String?, serverUrl: String? = null) {
        state.currentStreamName = streamName
        state.currentProtocol = protocol
        if (!serverUrl.isNullOrBlank()) {
            state.go2rtcServerUrl = serverUrl
        }
    }

    fun addLog(message: String) {
        logs.add(message)
    }

    fun setBurnInProtectionCallback(callback: (Boolean) -> Unit) {
        state.burnInProtectionCallback = callback
    }

    override fun serve(session: IHTTPSession): Response {
        val uri = session.uri
        val method = session.method

        if (uri != "/api/logs" && uri != "/api/status") {
            addLog("${method.name} $uri")
        }

        return when {
            uri == "/api/cameras" && method == Method.GET -> cameraHandlers.handleGetCameras()
            uri == "/api/camera-names" && method == Method.GET -> cameraHandlers.handleGetCameraNames()
            uri == "/api/cameras" && method == Method.POST -> cameraHandlers.handleSaveCameras(session)
            uri == "/api/config" && method == Method.POST -> streamHandlers.handleStreamConfig(session)
            uri == "/api/discover" && method == Method.POST -> discoveryHandlers.handleDiscoverCameras(session)
            uri == "/api/tour/start" && method == Method.POST -> tourHandlers.handleTourStart(session)
            uri == "/api/tour/stop" && method == Method.POST -> tourHandlers.handleTourStop()
            uri == "/api/logs" && method == Method.GET -> handleGetLogs()
            uri == "/api/save-server-url" && method == Method.POST -> discoveryHandlers.handleSaveServerUrl(session)
            uri == "/api/scan-cameras" && method == Method.POST -> discoveryHandlers.handleScanCameras()
            uri == "/api/status" && method == Method.GET -> streamHandlers.handleGetStatus()
            uri.startsWith("/api/camera/") && uri.endsWith("/toggle") && method == Method.POST -> cameraHandlers.handleToggleCamera(uri)
            uri == "/api/tour/status" && method == Method.GET -> tourHandlers.handleGetTourStatus()
            uri == "/api/default" && method == Method.POST -> streamHandlers.handleSetDefault(session)
            uri == "/api/default" && method == Method.GET -> streamHandlers.handleGetDefault()
            uri == "/api/burn-in/status" && method == Method.GET -> burnInHandlers.handleGetBurnInStatus()
            uri == "/api/burn-in/toggle" && method == Method.POST -> burnInHandlers.handleToggleBurnIn(session)

            uri == "/" -> assetServer.serveFile("index.html")
            uri.startsWith("/") -> assetServer.serveFile(uri.substring(1))
            else -> newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "Not Found")
        }
    }

    private fun handleGetLogs(): Response {
        val logsText = logs.text()
        return newFixedLengthResponse(Response.Status.OK, "text/plain", logsText)
    }

    fun getStreamHtml(streamUrl: String, streamName: String, protocol: String): String {
        return streamPage.getStreamHtml(streamUrl, streamName, protocol)
    }
}
