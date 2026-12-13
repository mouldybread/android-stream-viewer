package com.tpn.streamviewer.server

import androidx.core.content.edit
import com.tpn.streamviewer.CameraConfig
import com.tpn.streamviewer.data.CameraRepository
import com.tpn.streamviewer.esphome.entities.CameraInfo
import com.tpn.streamviewer.esphome.entities.HomeBackend
import com.tpn.streamviewer.esphome.entities.HomeEntities
import com.tpn.streamviewer.esphome.entities.HomeState
import com.tpn.streamviewer.player.PlayerKind
import com.tpn.streamviewer.security.CameraInput
import java.io.IOException

/**
 * What the ESPHome entities and services (#42) read and do. It reads the state the HTTP routes read
 * and acts through the callbacks the routes use, with the same checks:
 *
 * - stop, tour start and tour stop call the same screen callbacks as POST /api/stop and
 *   POST /api/tour/start and /stop; a command that needs the screen is kept until it opens (the
 *   202 rule), and the log says so;
 * - playing a camera calls the same screen callback as POST /api/config, with the go2rtc URL the
 *   app has saved. It is stricter than the route: the name must be one of the saved cameras;
 * - showing a camera plays it with the protocol saved for it;
 * - a camera's enabled flag is changed under the repository lock, as POST /api/camera/{id}/toggle
 *   does, but set to a value instead of flipped;
 * - burn-in is saved in the same preference and the same callback is called;
 * - the player and low-power settings go through [com.tpn.streamviewer.player.PlayerSettings];
 * - the default stream is checked and saved like POST /api/default.
 *
 * It does not call the route handlers (they take HTTP sessions and answer with HTTP responses),
 * so the few lines of each action are repeated here. A later change could move them into shared
 * functions that both use.
 *
 * The tour interval has no HTTP counterpart as a saved value (the route takes it per request), so
 * it is saved here in the app preferences under [KEY_TOUR_INTERVAL].
 */
internal class HomeControls(
    private val state: ServerState,
    private val log: LogBuffer,
    private val cameras: CameraRepository,
    private val onStreamConfig: (String, String, String) -> Boolean,
    private val onTourStart: (List<CameraConfig>, Int) -> Boolean,
    private val onTourStop: () -> Unit,
    private val onStop: () -> Unit
) : HomeBackend {

    override fun readState(): HomeState = HomeState(
        playing = state.currentStreamName != null,
        playingNow = state.currentStreamName ?: "",
        tourActive = state.isTourActive(),
        screenOpen = state.isDisplayAttached(),
        protocol = state.currentProtocol ?: "",
        burnIn = synchronized(state.appPrefs) { state.appPrefs.getBoolean(KEY_BURN_IN, true) },
        lowPower = state.playerSettings.lowPower,
        player = state.playerSettings.player.id,
        tourInterval = tourInterval(),
        defaultStream = state.defaultStreamName,
        cameraEnabled = cameras.loadCameras().associate { it.id to it.enabled }
    )

    override fun playerIds(): List<String> = PlayerKind.values().map { it.id }

    override fun streamNames(): List<String> =
        cameras.loadCameras().map { it.streamName }.filter { CameraInput.isValidStreamName(it) }.distinct()

    override fun cameras(): List<CameraInfo> =
        cameras.loadCameras()
            .filter { CameraInput.isValidId(it.id) && CameraInput.isValidStreamName(it.streamName) }
            .sortedBy { it.order }
            .map { CameraInfo(it.id, it.name, it.streamName, it.enabled) }

    override fun stop() {
        state.currentStreamName = null
        state.currentProtocol = null
        log.add("Stop requested (ESPHome API)")
        onStop()
    }

    override fun stopTour() {
        log.add("Tour stopped (ESPHome API)")
        onTourStop()
    }

    override fun startTour(intervalSeconds: Int) {
        val enabled = cameras.loadCameras().filter { it.enabled }
        if (enabled.isEmpty()) {
            log.add("Tour start failed: No enabled cameras (ESPHome API)")
            return
        }
        if (onTourStart(enabled, intervalSeconds)) {
            log.add("Tour started: ${enabled.size} cameras, ${intervalSeconds}s each (ESPHome API)")
        } else {
            log.add("Queued: tour of ${enabled.size} cameras (the screen is not open) (ESPHome API)")
        }
    }

    override fun playStream(name: String, protocol: String) {
        if (!CameraInput.isValidStreamName(name) || name !in streamNames()) {
            log.add("Play refused: not a saved camera (ESPHome API)")
            return
        }
        if (!CameraInput.isValidProtocol(protocol)) {
            log.add("Play refused: invalid protocol (ESPHome API)")
            return
        }
        val url = state.go2rtcServerUrl
        if (url.isBlank()) {
            log.add("Play refused: no go2rtc server is saved (ESPHome API)")
            return
        }
        if (onStreamConfig(url, name, protocol)) {
            state.currentStreamName = name
            state.currentProtocol = protocol
            log.add("Playing: $name (protocol: $protocol) (ESPHome API)")
        } else {
            log.add("Queued: $name (the screen is not open) (ESPHome API)")
        }
    }

    override fun showCamera(streamName: String) {
        val camera = cameras.loadCameras().firstOrNull { it.streamName == streamName }
        if (camera == null) {
            log.add("Show camera refused: not a saved camera (ESPHome API)")
            return
        }
        playStream(camera.streamName, camera.protocol)
    }

    override fun setCameraEnabled(id: String, enabled: Boolean) {
        if (!CameraInput.isValidId(id)) {
            log.add("Camera change refused: invalid camera id (ESPHome API)")
            return
        }
        // Read, change and write under the repository lock, so a toggle, a scan or this cannot overwrite each other.
        val camera = try {
            cameras.update { list ->
                val found = list.find { it.id == id }
                if (found == null) {
                    null
                } else {
                    found.enabled = enabled
                    found.copy()
                }
            }
        } catch (e: IOException) {
            log.add("Camera change failed: the camera list could not be saved (ESPHome API)")
            return
        }
        if (camera == null) {
            log.add("Camera change refused: camera not found (ESPHome API)")
        } else {
            log.add("Camera ${camera.name}: ${if (enabled) "enabled" else "disabled"} (ESPHome API)")
        }
    }

    override fun setBurnIn(enabled: Boolean) {
        synchronized(state.appPrefs) {
            state.appPrefs.edit { putBoolean(KEY_BURN_IN, enabled) }
        }
        state.burnInProtectionCallback?.invoke(enabled)
        log.add("Burn-in protection ${if (enabled) "enabled" else "disabled"} (ESPHome API)")
    }

    override fun setLowPower(enabled: Boolean) {
        state.playerSettings.update(null, enabled)
        log.add("Settings saved: lowPower=$enabled (ESPHome API)")
    }

    override fun setPlayer(id: String) {
        val player = PlayerKind.parse(id)
        if (player == null) {
            log.add("Settings refused: unknown player (ESPHome API)")
            return
        }
        state.playerSettings.update(player, null)
        log.add("Settings saved: player=${player.id} (ESPHome API)")
    }

    override fun setTourInterval(seconds: Int) {
        val value = seconds.coerceIn(HomeEntities.MIN_TOUR_INTERVAL, HomeEntities.MAX_TOUR_INTERVAL)
        synchronized(state.appPrefs) {
            state.appPrefs.edit { putInt(KEY_TOUR_INTERVAL, value) }
        }
        log.add("Tour interval set: ${value}s (ESPHome API)")
    }

    override fun setDefaultStream(name: String?) {
        if (name != null && !CameraInput.isValidStreamName(name)) {
            log.add("Default stream refused: invalid stream name (ESPHome API)")
            return
        }
        state.defaultStreamName = name
        synchronized(state.streamPrefs) {
            state.streamPrefs.edit { putString("default_stream", name) }
        }
        log.add("Default stream set: $name (ESPHome API)")
    }

    private fun tourInterval(): Int = synchronized(state.appPrefs) {
        state.appPrefs.getInt(KEY_TOUR_INTERVAL, HomeEntities.DEFAULT_TOUR_INTERVAL)
    }.coerceIn(HomeEntities.MIN_TOUR_INTERVAL, HomeEntities.MAX_TOUR_INTERVAL)

    companion object {
        const val KEY_BURN_IN = "burn_in_protection"
        const val KEY_TOUR_INTERVAL = "esphome_tour_interval"
    }
}
