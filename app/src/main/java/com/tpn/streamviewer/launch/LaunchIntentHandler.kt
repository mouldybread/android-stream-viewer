package com.tpn.streamviewer.launch

import android.content.Context
import android.content.Intent
import android.util.Log
import android.widget.Toast
import com.tpn.streamviewer.AndroidWebServer
import com.tpn.streamviewer.data.CameraStore
import com.tpn.streamviewer.player.PlayerController
import com.tpn.streamviewer.player.PlayerState

/** Handles the camera_name launch intent. It can only select a camera that is already saved. */
class LaunchIntentHandler(
    private val context: Context,
    private val cameraStore: CameraStore,
    private val state: PlayerState,
    private val player: PlayerController,
    private val serverProvider: () -> AndroidWebServer?
) {
    private val tag = "StreamViewer"

    @Suppress("DEPRECATION")
    private fun requestedCamera(intent: Intent): String? = try {
        IntentExtras.asText(intent.extras?.get(EXTRA_CAMERA_NAME))
    } catch (e: Exception) {
        Log.w(tag, "Could not read the launch extras", e)
        null
    }

    fun handleIntent(intent: Intent?) {
        if (intent == null) return
        val cameraName = requestedCamera(intent) ?: return

        Log.d(tag, "Intent received with camera_name: $cameraName")
        serverProvider()?.addLog("Intent: Loading camera '$cameraName'")

        val camera = IntentExtras.findCamera(cameraStore.loadCameras(), cameraName)
        if (camera == null) {
            Log.w(tag, "Camera not found: $cameraName")
            Toast.makeText(context, "Camera not found: $cameraName", Toast.LENGTH_SHORT).show()
            return
        }

        val serverUrl = serverProvider()?.getSavedGo2rtcUrl() ?: state.currentGo2rtcUrl
        if (serverUrl.isEmpty()) {
            Log.e(tag, "No go2rtc server URL configured")
            Toast.makeText(context, "Error: No server URL configured", Toast.LENGTH_LONG).show()
            return
        }

        Log.d(tag, "Playing camera: ${camera.name} (${camera.streamName})")
        // Clear pending jobs first so a switch from another camera cannot race.
        player.cancelPendingWork()
        player.playStream(serverUrl, camera.streamName, camera.protocol)
        Toast.makeText(context, "Loading: ${camera.name}", Toast.LENGTH_SHORT).show()
    }

    companion object {
        const val EXTRA_CAMERA_NAME = "camera_name"
    }
}
