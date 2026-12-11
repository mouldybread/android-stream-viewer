package com.tpn.streamviewer

import android.content.Context
import android.util.Log
import com.tpn.streamviewer.net.DeviceAddresses
import com.tpn.streamviewer.security.AccessControl
import com.tpn.streamviewer.security.GuardResult
import com.tpn.streamviewer.security.LoginService
import com.tpn.streamviewer.security.PrefsSecretStore
import com.tpn.streamviewer.security.RateLimiter
import com.tpn.streamviewer.security.Redact
import com.tpn.streamviewer.security.RequestGuard
import com.tpn.streamviewer.security.RequestInfo
import com.tpn.streamviewer.security.UrlPolicy
import com.tpn.streamviewer.server.AssetServer
import com.tpn.streamviewer.server.AuthHandlers
import com.tpn.streamviewer.server.BoundedAsyncRunner
import com.tpn.streamviewer.server.BurnInHandlers
import com.tpn.streamviewer.server.CameraHandlers
import com.tpn.streamviewer.server.DiscoveryHandlers
import com.tpn.streamviewer.server.LogBuffer
import com.tpn.streamviewer.server.Responses
import com.tpn.streamviewer.server.ServerState
import com.tpn.streamviewer.server.StreamHandlers
import com.tpn.streamviewer.server.StreamPage
import com.tpn.streamviewer.server.TourHandlers
import fi.iki.elonen.NanoHTTPD
import org.json.JSONObject

/**
 * NanoHTTPD shell: the request guard, the routing table and the small public surface
 * MainActivity uses. Every request goes through [RequestGuard] before any route runs.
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

    private val access = AccessControl(PrefsSecretStore(context))
    private val limiter = RateLimiter()
    private val guard = RequestGuard(access, limiter, port, { DeviceAddresses.get() })
    private val urlPolicy = UrlPolicy({ state.go2rtcServerUrl })

    private val authHandlers = AuthHandlers(LoginService(access, limiter), access, logs)
    private val cameraHandlers = CameraHandlers(logs, getCameras, saveCameras)
    private val streamHandlers = StreamHandlers(state, logs, urlPolicy, onStreamConfig)
    private val tourHandlers = TourHandlers(state, logs, getCameras, onTourStart, onTourStop)
    private val discoveryHandlers = DiscoveryHandlers(state, logs, urlPolicy, getCameras, saveCameras)
    private val burnInHandlers = BurnInHandlers(state, logs)
    private val assetServer = AssetServer(context, logs)
    private val streamPage = StreamPage(context, logs)

    @Volatile
    private var lastRefusalLog = 0L

    init {
        setAsyncRunner(BoundedAsyncRunner())

        // The code exists from the first start, so the on-device screen can show it.
        access.currentCode()

        Log.d(tag, "Server initialized on port $port")
        addLog("Server initialized on port $port")

        state.go2rtcServerUrl = synchronized(state.appPrefs) {
            state.appPrefs.getString("go2rtc_server_url", "") ?: ""
        }

        if (state.go2rtcServerUrl.isNotEmpty()) {
            addLog("Loaded go2rtc URL: ${Redact.url(state.go2rtcServerUrl)}")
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
        val peer = session.remoteIpAddress ?: "unknown"

        val decision = guard.check(RequestInfo(method.name, uri, session.headers, peer))
        if (decision is GuardResult.Reject) {
            logRefusal(decision.status, method.name, uri, peer)
            return Responses.secure(Responses.reject(decision), uri)
        }

        if (uri != "/api/logs" && uri != "/api/status") {
            addLog("${method.name} ${Redact.path(uri)}")
        }

        val response = try {
            route(session, uri, method, peer)
        } catch (e: Exception) {
            Log.e(tag, "Unhandled error", e)
            Responses.error(Response.Status.INTERNAL_ERROR, "Internal error")
        }
        return Responses.secure(response, uri)
    }

    private fun route(session: IHTTPSession, uri: String, method: Method, peer: String): Response {
        val isRead = method == Method.GET || method == Method.HEAD
        return when {
            uri == "/api/health" && method == Method.GET ->
                Responses.json(Response.Status.OK, JSONObject().put("status", "ok"))
            uri == "/api/login" && method == Method.POST -> authHandlers.handleLogin(session, peer)
            uri == "/api/logout" && method == Method.POST -> authHandlers.handleLogout(session)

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

            isRead && uri == "/" -> assetServer.serveFile("index.html")
            isRead && uri.startsWith("/") -> assetServer.serveFile(uri.substring(1))
            else -> newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "Not Found")
        }
    }

    /** One line a second at most, so a flood of refused requests cannot push real entries out. */
    private fun logRefusal(status: Int, method: String, uri: String, peer: String) {
        if (status == 302) return
        val now = System.currentTimeMillis()
        if (now - lastRefusalLog < 1000L) return
        lastRefusalLog = now
        addLog("Refused $status $method ${Redact.path(uri)} from $peer")
    }

    private fun handleGetLogs(): Response {
        val logsText = logs.text()
        return newFixedLengthResponse(Response.Status.OK, "text/plain", logsText)
    }

    fun getStreamHtml(streamUrl: String, streamName: String, protocol: String): String {
        return streamPage.getStreamHtml(streamUrl, streamName, protocol)
    }
}
