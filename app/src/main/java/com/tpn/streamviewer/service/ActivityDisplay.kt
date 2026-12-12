package com.tpn.streamviewer.service

import android.app.Activity
import android.util.Log
import com.tpn.streamviewer.CameraConfig
import com.tpn.streamviewer.burnin.BurnInController
import com.tpn.streamviewer.player.PlaybackStopper
import com.tpn.streamviewer.player.PlayerController
import com.tpn.streamviewer.tour.TourController

/** The screen as the web server sees it: every command runs on the main thread. */
class ActivityDisplay(
    private val activity: Activity,
    private val player: PlayerController,
    private val tour: TourController,
    private val stopper: PlaybackStopper,
    private val burnIn: BurnInController
) : Display {
    private val tag = "StreamViewer"

    override val tourActive: Boolean get() = tour.tourActive

    override fun playStream(go2rtcUrl: String, streamName: String, protocol: String) =
        onUi("play") { player.playStream(go2rtcUrl, streamName, protocol) }

    override fun startTour(cameras: List<CameraConfig>, duration: Int) =
        onUi("tour start") { tour.startTour(cameras, duration) }

    override fun stopTour() = onUi("tour stop") { tour.stopTour() }

    override fun stopPlayback() = onUi("stop") { stopper.stop() }

    override fun setBurnIn(enabled: Boolean) = onUi("burn-in") { burnIn.setBurnInProtection(enabled) }

    override fun publishState() = onUi("publish state") { player.publishState() }

    private fun onUi(what: String, block: () -> Unit) {
        activity.runOnUiThread {
            try {
                block()
            } catch (e: Exception) {
                Log.e(tag, "Error in $what", e)
            }
        }
    }
}
