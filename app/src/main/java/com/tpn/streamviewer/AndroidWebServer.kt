package com.tpn.streamviewer

import android.content.Context
import android.util.Log
import com.tpn.streamviewer.data.CameraRepository
import com.tpn.streamviewer.esphome.EsphomeAdmin
import com.tpn.streamviewer.esphome.EsphomeIdentityStore
import com.tpn.streamviewer.esphome.EsphomeKeyStore
import com.tpn.streamviewer.esphome.EsphomeRuntime
import com.tpn.streamviewer.esphome.EsphomeSettings
import com.tpn.streamviewer.esphome.entities.HomeBackend
import com.tpn.streamviewer.net.DeviceAddresses
import com.tpn.streamviewer.player.PlaybackMetrics
import com.tpn.streamviewer.security.AccessControl
import com.tpn.streamviewer.security.GuardResult
import com.tpn.streamviewer.security.LoginService
import com.tpn.streamviewer.security.PrefsSecretStore
import com.tpn.streamviewer.security.RateLimiter
import com.tpn.streamviewer.security.Redact
import com.tpn.streamviewer.security.RequestGuard
import com.tpn.streamviewer.security.RequestInfo
import com.tpn.streamviewer.security.UrlPolicy
import com.tpn.streamviewer.server.ApiRoutes
import com.tpn.streamviewer.server.AssetServer
import com.tpn.streamviewer.server.AuthHandlers
import com.tpn.streamviewer.server.BoundedAsyncRunner
import com.tpn.streamviewer.server.BurnInHandlers
import com.tpn.streamviewer.server.CameraHandlers
import com.tpn.streamviewer.server.DiscoveryHandlers
import com.tpn.streamviewer.server.EsphomeHandlers
import com.tpn.streamviewer.server.HomeControls
import com.tpn.streamviewer.server.LogBuffer
import com.tpn.streamviewer.server.Responses
import com.tpn.streamviewer.server.ServerState
import com.tpn.streamviewer.server.SettingsHandlers
import com.tpn.streamviewer.server.StreamHandlers
import com.tpn.streamviewer.server.StreamPage
import com.tpn.streamviewer.server.TourHandlers
import fi.iki.elonen.NanoHTTPD
import org.json.JSONObject

/**
 * NanoHTTPD shell: the request guard, the routing table and the small public surface the app
 * uses. Every request goes through [RequestGuard] before any route runs. The server is owned by
 * the foreground service; it reaches the screen only through the callbacks it is given.
 *
 * [onStreamConfig] and [onTourStart] return true when the screen took the command and false when
 * it was kept for later (the API answers 202).
 */
class AndroidWebServer(
    port: Int,
    context: Context,
    cameras: CameraRepository,
    onStreamConfig: (String, String, String) -> Boolean,
    onTourStart: (List<CameraConfig>, Int) -> Boolean,
    onTourStop: () -> Unit,
    onStop: () -> Unit,
    tourActive: () -> Boolean,
    displayAttached: () -> Boolean
) : NanoHTTPD(port) {

    private val tag = "AndroidWebServer"
    private val logs = LogBuffer(tag)
    private val state = ServerState(context)

    private val secrets = PrefsSecretStore(context)
    private val access = AccessControl(secrets)
    private val limiter = RateLimiter()
    private val guard = RequestGuard(access, limiter, port, { DeviceAddresses.get() })
    private val urlPolicy = UrlPolicy({ state.go2rtcServerUrl })

    private val authHandlers = AuthHandlers(LoginService(access, limiter), access, logs)
    private val cameraHandlers = CameraHandlers(logs, cameras)
    private val streamHandlers = StreamHandlers(state, logs, urlPolicy, onStreamConfig, onStop)
    private val tourHandlers = TourHandlers(state, logs, cameras, onTourStart, onTourStop)
    private val discoveryHandlers = DiscoveryHandlers(state, logs, urlPolicy, cameras)
    private val burnInHandlers = BurnInHandlers(state, logs)
    private val settingsHandlers = SettingsHandlers(state, logs)
    private val assetServer = AssetServer(context, logs)
    private val streamPage = StreamPage(context, logs)

    /** What the ESPHome API reads and does (#42). It shares the state and the callbacks of the routes. */
    private val homeControls = HomeControls(state, logs, cameras, onStreamConfig, onTourStart, onTourStop, onStop)

    /** The Home Assistant (ESPHome) box of the page: the switch, the key and the client count (#42, CP8). */
    private val esphomeHandlers = EsphomeHandlers(
        EsphomeAdmin(
            settings = EsphomeSettings(secrets),
            keys = EsphomeKeyStore(secrets),
            identity = { EsphomeIdentityStore(secrets).identity() },
            link = { EsphomeRuntime.link },
            settingsChanged = { EsphomeRuntime.onSettingsChanged?.invoke() }
        ),
        logs
    )

    @Volatile
    private var lastRefusalLog = 0L

    init {
        setAsyncRunner(BoundedAsyncRunner())

        state.tourActiveProvider = tourActive
        state.displayAttachedProvider = displayAttached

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

    /** The controls the ESPHome API uses. They act on the same state and callbacks as the routes. */
    fun homeBackend(): HomeBackend = homeControls

    fun updatePlaybackState(streamName: String?, protocol: String?, serverUrl: String? = null) {
        state.currentStreamName = streamName
        state.currentProtocol = protocol
        if (!serverUrl.isNullOrBlank()) {
            state.go2rtcServerUrl = serverUrl
        }
    }

    /** The screen's player reports through this; the `playback` object of GET /api/status reads it. */
    fun setPlaybackMetricsProvider(provider: (() -> PlaybackMetrics)?) {
        state.playbackMetricsProvider = provider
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

        // Reads are polled constantly (Home Assistant, the web page), so only changes are logged.
        if (method != Method.GET && method != Method.HEAD) {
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
        if (uri.startsWith("/api/")) return routeApi(session, uri, method, peer)

        return when (method) {
            Method.GET, Method.HEAD ->
                if (uri == "/") assetServer.serveFile("index.html") else assetServer.serveFile(uri.substring(1))
            else -> Responses.methodNotAllowed("GET, HEAD")
        }
    }

    /** 404 for a path that does not exist, 405 with Allow for a known path with the wrong method. */
    private fun routeApi(session: IHTTPSession, uri: String, method: Method, peer: String): Response {
        val allowed = ApiRoutes.allowedMethods(uri)
            ?: return Responses.error(Response.Status.NOT_FOUND, "Not found")
        val verb = if (method == Method.HEAD) "GET" else method.name
        if (verb !in allowed) return Responses.methodNotAllowed(ApiRoutes.allowHeader(allowed))

        return when ("$verb ${ApiRoutes.pattern(uri)}") {
            "GET /api/health" -> Responses.json(Response.Status.OK, JSONObject().put("status", "ok"))
            "POST /api/login" -> authHandlers.handleLogin(session, peer)
            "POST /api/logout" -> authHandlers.handleLogout(session)

            "GET /api/cameras" -> cameraHandlers.handleGetCameras()
            "GET /api/camera-names" -> cameraHandlers.handleGetCameraNames()
            "POST /api/cameras" -> cameraHandlers.handleSaveCameras(session)
            "POST /api/camera/{id}/toggle" -> cameraHandlers.handleToggleCamera(ApiRoutes.toggleCameraId(uri) ?: "")

            "POST /api/config" -> streamHandlers.handleStreamConfig(session)
            "POST /api/discover" -> discoveryHandlers.handleDiscoverCameras(session)
            "POST /api/add-stream" -> discoveryHandlers.handleAddStream(session)
            "POST /api/save-server-url" -> discoveryHandlers.handleSaveServerUrl(session)
            "POST /api/scan-cameras" -> discoveryHandlers.handleScanCameras()
            "GET /api/status" -> streamHandlers.handleGetStatus()
            "POST /api/stop" -> streamHandlers.handleStop()

            "POST /api/tour/start" -> tourHandlers.handleTourStart(session)
            "POST /api/tour/stop" -> tourHandlers.handleTourStop()
            "GET /api/tour/status" -> tourHandlers.handleGetTourStatus()

            "GET /api/default" -> streamHandlers.handleGetDefault()
            "POST /api/default" -> streamHandlers.handleSetDefault(session)

            "GET /api/settings" -> settingsHandlers.handleGetSettings()
            "POST /api/settings" -> settingsHandlers.handleSetSettings(session)

            "GET /api/logs" -> handleGetLogs()
            "GET /api/burn-in/status" -> burnInHandlers.handleGetBurnInStatus()
            "POST /api/burn-in/toggle" -> burnInHandlers.handleToggleBurnIn(session)

            "GET /api/esphome/status" -> esphomeHandlers.handleGetStatus()
            "POST /api/esphome/settings" -> esphomeHandlers.handleSetSettings(session)
            "GET /api/esphome/key" -> esphomeHandlers.handleGetKey()
            "POST /api/esphome/regenerate-key" -> esphomeHandlers.handleRegenerateKey()

            else -> Responses.error(Response.Status.NOT_FOUND, "Not found")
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
