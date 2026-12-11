package com.tpn.streamviewer.server

import android.annotation.SuppressLint
import android.app.Activity
import android.util.Log
import android.widget.TextView
import android.widget.Toast
import com.tpn.streamviewer.AndroidWebServer
import com.tpn.streamviewer.burnin.BurnInController
import com.tpn.streamviewer.data.CameraStore
import com.tpn.streamviewer.net.LocalAddress
import com.tpn.streamviewer.player.PlaceholderScreen
import com.tpn.streamviewer.player.PlayerController
import com.tpn.streamviewer.player.PlayerState
import com.tpn.streamviewer.tour.TourController
import java.io.IOException

/**
 * Creates and owns the web server for the Activity. Moved from MainActivity.startWebServer
 * and tryAlternativePort (the port fallback is unchanged and is removed in P3).
 */
class WebServerHost(
    private val activity: Activity,
    private val cameraStore: CameraStore,
    private val player: PlayerController,
    private val tour: TourController,
    private val burnIn: BurnInController,
    private val placeholder: PlaceholderScreen,
    private val state: PlayerState,
    private val ipTextView: TextView
) {
    private val tag = "StreamViewer"

    var webServer: AndroidWebServer? = null
        private set
    var currentPort = 9090
        private set

    @SuppressLint("SetTextI18n")
    fun startWebServer() {
        try {
            Log.d(tag, "Attempting to start server on port $currentPort")

            webServer = AndroidWebServer(
                currentPort,
                activity.applicationContext,
                onStreamConfig = { go2rtcUrl, streamName, protocol ->
                    activity.runOnUiThread {
                        try {
                            player.playStream(go2rtcUrl, streamName, protocol)
                        } catch (e: Exception) {
                            Log.e(tag, "Error in callback", e)
                        }
                    }
                },
                onTourStart = { cameras, duration ->
                    activity.runOnUiThread {
                        try {
                            tour.startTour(cameras, duration)
                        } catch (e: Exception) {
                            Log.e(tag, "Error starting tour", e)
                        }
                    }
                },
                onTourStop = {
                    activity.runOnUiThread {
                        try {
                            tour.stopTour()
                        } catch (e: Exception) {
                            Log.e(tag, "Error stopping tour", e)
                        }
                    }
                },
                getCameras = { cameraStore.loadCameras() },
                saveCameras = { cameras -> cameraStore.saveCameras(cameras) }
            )

            webServer?.setBurnInProtectionCallback { enabled ->
                activity.runOnUiThread {
                    burnIn.setBurnInProtection(enabled)
                }
            }

            webServer?.start(fi.iki.elonen.NanoHTTPD.SOCKET_READ_TIMEOUT, false)
            val ipAddress = LocalAddress.get(activity)
            Log.d(tag, "Server started on $ipAddress:$currentPort")

            activity.runOnUiThread {
                ipTextView.text = ""
            }
        } catch (e: java.net.BindException) {
            Log.e(tag, "BindException - Port already in use", e)
            tryAlternativePort()
        } catch (e: IOException) {
            Log.e(tag, "IOException starting web server", e)
            Toast.makeText(activity, "IO Error: ${e.message}", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Log.e(tag, "Exception starting web server", e)
            Toast.makeText(activity, "Error: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    /** The webServer lines of MainActivity.onDestroy. */
    fun stop() {
        webServer?.stop()
        webServer = null
    }

    @SuppressLint("SetTextI18n")
    private fun tryAlternativePort() {
        Thread {
            val alternativePorts = listOf(9999, 8000, 5000, 3000, 7777)

            for (port in alternativePorts) {
                try {
                    Log.d(tag, "Trying alternative port $port")
                    webServer?.stop()
                    Thread.sleep(100)

                    val newServer = AndroidWebServer(
                        port,
                        activity.applicationContext,
                        onStreamConfig = { go2rtcUrl, streamName, protocol ->
                            activity.runOnUiThread {
                                try {
                                    player.playStream(go2rtcUrl, streamName, protocol)
                                } catch (e: Exception) {
                                    Log.e(tag, "Error in callback", e)
                                }
                            }
                        },
                        onTourStart = { cameras, duration ->
                            activity.runOnUiThread {
                                try {
                                    tour.startTour(cameras, duration)
                                } catch (e: Exception) {
                                    Log.e(tag, "Error starting tour", e)
                                }
                            }
                        },
                        onTourStop = {
                            activity.runOnUiThread {
                                try {
                                    tour.stopTour()
                                } catch (e: Exception) {
                                    Log.e(tag, "Error stopping tour", e)
                                }
                            }
                        },
                        getCameras = { cameraStore.loadCameras() },
                        saveCameras = { cameras -> cameraStore.saveCameras(cameras) }
                    )

                    newServer.setBurnInProtectionCallback { enabled ->
                        activity.runOnUiThread {
                            burnIn.setBurnInProtection(enabled)
                        }
                    }

                    newServer.start(fi.iki.elonen.NanoHTTPD.SOCKET_READ_TIMEOUT, false)
                    webServer = newServer
                    currentPort = port
                    val ipAddress = LocalAddress.get(activity)

                    Log.d(tag, "Server started on alternative port $port")

                    activity.runOnUiThread {
                        ipTextView.text = "http://$ipAddress:$port"
                        if (state.currentStreamName.isEmpty()) {
                            placeholder.show()
                        }
                        Toast.makeText(
                            activity,
                            "Server: http://$ipAddress:$port",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                    return@Thread
                } catch (e: Exception) {
                    Log.e(tag, "Port $port failed: ${e.message}")
                }
            }

            activity.runOnUiThread {
                Toast.makeText(
                    activity,
                    "Could not start server on any port",
                    Toast.LENGTH_LONG
                ).show()
            }
        }.start()
    }
}
