package com.tpn.streamviewer.esphome

import com.tpn.streamviewer.esphome.entities.CameraInfo
import com.tpn.streamviewer.esphome.entities.HomeBackend
import com.tpn.streamviewer.esphome.entities.HomeState
import com.tpn.streamviewer.player.PlayerKind

/**
 * The backend the ESPHome server uses. It asks [current] for the web server's backend every time,
 * so the ESPHome server and the web server can restart separately. While there is no web server it
 * reports the default state and ignores every command.
 */
class LiveHomeBackend(private val current: () -> HomeBackend?) : HomeBackend {
    override fun readState(): HomeState = current()?.readState() ?: HomeState()

    override fun playerIds(): List<String> = PlayerKind.values().map { it.id }

    override fun streamNames(): List<String> = current()?.streamNames() ?: emptyList()

    override fun stop() {
        current()?.stop()
    }

    override fun stopTour() {
        current()?.stopTour()
    }

    override fun startTour(intervalSeconds: Int) {
        current()?.startTour(intervalSeconds)
    }

    override fun setBurnIn(enabled: Boolean) {
        current()?.setBurnIn(enabled)
    }

    override fun setLowPower(enabled: Boolean) {
        current()?.setLowPower(enabled)
    }

    override fun setPlayer(id: String) {
        current()?.setPlayer(id)
    }

    override fun setTourInterval(seconds: Int) {
        current()?.setTourInterval(seconds)
    }

    override fun setDefaultStream(name: String?) {
        current()?.setDefaultStream(name)
    }

    override fun playStream(name: String, protocol: String) {
        current()?.playStream(name, protocol)
    }

    override fun cameras(): List<CameraInfo> = current()?.cameras() ?: emptyList()

    override fun setCameraEnabled(id: String, enabled: Boolean) {
        current()?.setCameraEnabled(id, enabled)
    }

    override fun showCamera(streamName: String) {
        current()?.showCamera(streamName)
    }
}
