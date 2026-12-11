package com.tpn.streamviewer.player

import android.util.Log
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import com.tpn.streamviewer.AndroidWebServer
import com.tpn.streamviewer.tour.TourController

/**
 * POST /api/stop: ends a tour and playback and returns the screen to the idle placeholder.
 *
 * Loading the placeholder replaces the stream page, which closes its WebSocket and cancels every
 * timer the page owns (the reconnect, retry and ICE timers), so none of them can restart the stream.
 */
class PlaybackStopper(
    private val tour: TourController,
    private val player: PlayerController,
    private val state: PlayerState,
    private val statusOverlay: FrameLayout,
    private val errorTextView: TextView,
    private val placeholder: PlaceholderScreen,
    private val serverProvider: () -> AndroidWebServer?,
    private val isBurnInBlankActive: () -> Boolean
) {
    private val tag = "StreamViewer"

    /** Must run on the main thread. */
    fun stop() {
        tour.stopTour()
        player.cancelPendingWork()
        state.currentStreamName = ""
        serverProvider()?.updatePlaybackState(null, null)

        statusOverlay.visibility = View.GONE
        errorTextView.visibility = View.GONE

        // During a burn-in blank the screen stays blank; the restore then finds no stream and
        // shows the placeholder.
        if (!isBurnInBlankActive()) {
            placeholder.show()
        }

        serverProvider()?.addLog("Playback stopped")
        Log.d(tag, "Playback stopped")
    }
}
