package com.tpn.streamviewer.launch

import android.content.Context
import android.content.Intent
import android.util.Log
import android.widget.Toast
import com.tpn.streamviewer.AndroidWebServer
import com.tpn.streamviewer.data.CameraStore
import com.tpn.streamviewer.player.PlayerController
import com.tpn.streamviewer.player.PlayerState

/** Handles the camera_name launch intent. Moved from MainActivity.handleIntent. */
class LaunchIntentHandler(
    private val context: Context,
    private val cameraStore: CameraStore,
    private val state: PlayerState,
    private val player: PlayerController,
    private val serverProvider: () -> AndroidWebServer?
) {
    private val tag = "StreamViewer"

    fun handleIntent(intent: Intent?) {
        intent?.let {
            val cameraName = it.getStringExtra("camera_name")
            if (cameraName != null) {
                Log.d(tag, "Intent received with camera_name: $cameraName")
                serverProvider()?.addLog("Intent: Loading camera '$cameraName'")

                val cameras = cameraStore.loadCameras()
                val camera = cameras.find { cam ->
                    cam.name.equals(cameraName, ignoreCase = true) ||
                            cam.streamName.equals(cameraName, ignoreCase = true)
                }

                if (camera != null) {
                    val serverUrl = serverProvider()?.getSavedGo2rtcUrl() ?: state.currentGo2rtcUrl
                    if (serverUrl.isNotEmpty()) {
                        Log.d(tag, "Playing camera: ${camera.name} (${camera.streamName})")

                        // CLEAR ALL PENDING JOBS TO PREVENT RACE CONDITIONS
                        player.cancelPendingWork()

                        player.playStream(serverUrl, camera.streamName, camera.protocol)
                        Toast.makeText(context, "Loading: ${camera.name}", Toast.LENGTH_SHORT).show()
                    } else {
                        Log.e(tag, "No go2rtc server URL configured")
                        Toast.makeText(context, "Error: No server URL configured", Toast.LENGTH_LONG).show()
                    }
                } else {
                    Log.w(tag, "Camera not found: $cameraName")
                    Toast.makeText(context, "Camera not found: $cameraName", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
}
