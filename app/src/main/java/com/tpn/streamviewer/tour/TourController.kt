package com.tpn.streamviewer.tour

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast
import com.tpn.streamviewer.AndroidWebServer
import com.tpn.streamviewer.CameraConfig
import com.tpn.streamviewer.player.PlayerController
import com.tpn.streamviewer.player.PlayerState

/** Camera tour scheduling. Moved from MainActivity (startTour, playNextTourCamera, stopTour). */
class TourController(
    private val context: Context,
    private val player: PlayerController,
    private val state: PlayerState,
    private val serverProvider: () -> AndroidWebServer?
) {
    private val tag = "StreamViewer"

    private var tourCameras: List<CameraConfig> = emptyList()
    private val tourHandler = Handler(Looper.getMainLooper())
    var tourActive = false
        private set
    private var tourDuration: Int = 10
    private var tourCurrentIndex: Int = 0

    fun startTour(cameras: List<CameraConfig>, duration: Int) {
        if (cameras.isEmpty()) {
            Toast.makeText(context, "No cameras for tour", Toast.LENGTH_SHORT).show()
            return
        }

        stopTour()

        tourActive = true
        tourCameras = cameras
        tourDuration = maxOf(duration, 5) // Enforce 5s minimum safety margin for tours
        tourCurrentIndex = 0

        Log.d(tag, "Starting tour with ${cameras.size} cameras, ${tourDuration}s each")
        Toast.makeText(context, "Tour started: ${cameras.size} cameras", Toast.LENGTH_SHORT).show()

        playNextTourCamera()
    }

    private fun playNextTourCamera() {
        if (!tourActive || tourCameras.isEmpty()) return

        val camera = tourCameras[tourCurrentIndex]
        val serverUrl = serverProvider()?.getSavedGo2rtcUrl() ?: state.currentGo2rtcUrl

        if (serverUrl.isEmpty()) {
            Log.e(tag, "Tour error: No go2rtc server URL configured")
            stopTour()
            return
        }

        Log.d(tag, "Tour: Playing camera ${tourCurrentIndex + 1}/${tourCameras.size}: ${camera.name}")

        player.playStream(serverUrl, camera.streamName, camera.protocol)

        tourCurrentIndex = (tourCurrentIndex + 1) % tourCameras.size

        tourHandler.postDelayed({
            playNextTourCamera()
        }, (tourDuration * 1000L))
    }

    fun stopTour() {
        if (!tourActive) return

        tourActive = false
        tourHandler.removeCallbacksAndMessages(null)
        Toast.makeText(context, "Tour stopped", Toast.LENGTH_SHORT).show()
        Log.d(tag, "Tour stopped")
    }

    /** The tourHandler line of MainActivity.onDestroy. */
    fun release() {
        tourHandler.removeCallbacksAndMessages(null)
    }
}
