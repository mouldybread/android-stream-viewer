package com.tpn.streamviewer.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import androidx.core.app.NotificationCompat
import com.tpn.streamviewer.AndroidWebServer
import com.tpn.streamviewer.BuildConfig
import com.tpn.streamviewer.MainActivity
import com.tpn.streamviewer.R
import com.tpn.streamviewer.data.CameraStore
import com.tpn.streamviewer.esphome.EsphomeIdentityStore
import com.tpn.streamviewer.esphome.EsphomeKeyStore
import com.tpn.streamviewer.esphome.EsphomeMdns
import com.tpn.streamviewer.esphome.EsphomeRuntime
import com.tpn.streamviewer.esphome.EsphomeSettings
import com.tpn.streamviewer.esphome.LiveHomeBackend
import com.tpn.streamviewer.esphome.server.EsphomeServer
import com.tpn.streamviewer.esphome.server.PortFallback
import com.tpn.streamviewer.net.LocalAddress
import com.tpn.streamviewer.security.PrefsSecretStore
import com.tpn.streamviewer.supervisor.ManagedServer
import com.tpn.streamviewer.supervisor.ServerSupervisor
import com.tpn.streamviewer.supervisor.SupervisorState
import fi.iki.elonen.NanoHTTPD

/**
 * Owns the web server so the API keeps answering when the screen is closed and after a reboot.
 * A [ServerSupervisor] keeps the server alive: every start, the 60 second check and every retry
 * call its reconcile(). The Activity is only a screen that attaches to [ServerHolder.display].
 * [ServiceWatchdog] starts the service again when the system stopped it after a process kill.
 *
 * A second [ServerSupervisor] runs the ESPHome API server (#42) the same way. It is switched by
 * [EsphomeSettings.enabled], which is off by default, so by default it starts nothing. The
 * ESPHome server reads and controls the app through the web server's controls, found through
 * [ServerHolder.server] each time, so either server can restart without the other.
 *
 * The ESPHome server uses the Noise key of [EsphomeKeyStore], made the first time the server
 * starts. Plaintext clients are served only in debug builds; a release build accepts encrypted
 * clients only. The mDNS record ([EsphomeMdns]) is made after the ESPHome server is listening
 * and removed before it stops, so Home Assistant never finds a device that is not there.
 *
 * The page switches the ESPHome server through [EsphomeRuntime]: the web route saves the switch
 * and calls [EsphomeRuntime.onSettingsChanged], which this service answers with a reconcile on
 * the main thread. While the server runs it is in [EsphomeRuntime.link], so the page can show the
 * clients and close them when the key changes.
 */
class StreamViewerService : Service() {
    private val tag = "StreamViewerService"
    private val handler = Handler(Looper.getMainLooper())
    private var statusText = "Starting the web server"
    private var periodicCheck: Runnable? = null
    private var destroyed = false
    private lateinit var supervisor: ServerSupervisor
    private lateinit var esphomeSupervisor: ServerSupervisor
    private var lastEsphomeState: SupervisorState? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
        ServerHolder.display.onNeedDisplay = { requestDisplay() }
        supervisor = ServerSupervisor(
            scheduler = HandlerScheduler(handler),
            isEnabled = { true },
            prepare = { promoteToForeground() },
            startServer = { startServer() },
            onState = { onSupervisorState(it) },
            onGiveUp = {
                ServiceWatchdog.cancel(applicationContext)
                stopSelf()
            }
        )

        val secrets = PrefsSecretStore(applicationContext)
        val esphomeSettings = EsphomeSettings(secrets)
        esphomeSupervisor = ServerSupervisor(
            scheduler = HandlerScheduler(handler),
            isEnabled = { esphomeSettings.enabled },
            prepare = {},
            startServer = { startEsphomeServer(secrets) },
            onState = { state ->
                // The check runs every minute; only a change is worth a log line.
                if (state != lastEsphomeState) {
                    lastEsphomeState = state
                    Log.i(tag, "ESPHome API: $state")
                }
            }
        )
        // The web route calls this from its own thread; the supervisor must run on the main one.
        EsphomeRuntime.onSettingsChanged = {
            handler.post { if (!destroyed) esphomeSupervisor.reconcile() }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ServiceWatchdog.arm(applicationContext)
        supervisor.reconcile()
        esphomeSupervisor.reconcile()
        schedulePeriodicCheck()
        return if (supervisor.isShutDown) START_NOT_STICKY else START_STICKY
    }

    override fun onDestroy() {
        // Set first: shutdown() reports Stopped, and a notification posted now would stay behind
        // when the system stops a service that never reached the foreground.
        destroyed = true
        periodicCheck?.let { handler.removeCallbacks(it) }
        periodicCheck = null
        ServerHolder.display.onNeedDisplay = {}
        EsphomeRuntime.onSettingsChanged = null
        esphomeSupervisor.shutdown()
        supervisor.shutdown()
        EsphomeRuntime.link = null
        super.onDestroy()
    }

    private fun schedulePeriodicCheck() {
        val check = periodicCheck ?: Runnable {
            supervisor.reconcile()
            esphomeSupervisor.reconcile()
            if (!supervisor.isShutDown) {
                periodicCheck?.let { handler.postDelayed(it, CHECK_INTERVAL_MS) }
            }
        }.also { periodicCheck = it }
        handler.removeCallbacks(check)
        handler.postDelayed(check, CHECK_INTERVAL_MS)
    }

    private fun startServer(): ManagedServer {
        val display = ServerHolder.display
        val server = AndroidWebServer(
            ServerHolder.PORT,
            applicationContext,
            CameraStore(applicationContext),
            onStreamConfig = { url, name, protocol -> display.play(url, name, protocol) },
            onTourStart = { cameras, duration -> display.startTour(cameras, duration) },
            onTourStop = { display.stopTour() },
            onStop = { display.stopPlayback() },
            tourActive = { display.tourActive },
            displayAttached = { display.attached }
        )
        server.setBurnInProtectionCallback { enabled -> display.setBurnIn(enabled) }
        server.start(NanoHTTPD.SOCKET_READ_TIMEOUT, false)
        ServerHolder.server = server
        // A screen that started a stream before this server existed tells it what is playing.
        display.serverStarted()

        return object : ManagedServer {
            override val isAlive: Boolean get() = server.isAlive

            override fun stop() {
                if (ServerHolder.server === server) ServerHolder.server = null
                server.stop()
            }
        }
    }

    private fun startEsphomeServer(secrets: PrefsSecretStore): ManagedServer {
        val keys = EsphomeKeyStore(secrets)
        // Make the key now, so it exists before the first client and before the page shows it.
        keys.key().fill(0)
        val identity = EsphomeIdentityStore(secrets).identity()
        // Every start begins at the preferred port. A port in use moves on to the next one; every
        // port in use is a failed start, which the supervisor retries as before.
        val server = PortFallback.firstFree(EsphomeSettings.PORT, PortFallback.DEFAULT_TRIES) { port ->
            EsphomeServer.start(
                identity,
                port,
                EsphomeServer.Limits(allowPlaintext = BuildConfig.DEBUG),
                LiveHomeBackend { ServerHolder.server?.homeBackend() },
                noiseKey = { keys.key() }
            ) { Log.i("EsphomeServer", it) }
        }
        if (server.port != EsphomeSettings.PORT) {
            Log.w("EsphomeServer", "Port ${EsphomeSettings.PORT} is in use. The ESPHome API uses port ${server.port} instead.")
        }
        // The page reads the client count and closes the clients through this link.
        EsphomeRuntime.link = server

        // After the server is listening. start() reports its own problems and does not throw.
        val mdns = EsphomeMdns(applicationContext) { Log.i("EsphomeMdns", it) }
        mdns.start(identity, server.port)

        return object : ManagedServer {
            override val isAlive: Boolean get() = server.isAlive

            override fun stop() {
                if (EsphomeRuntime.link === server) EsphomeRuntime.link = null
                // First, so Home Assistant stops finding a device that is going away.
                mdns.stop()
                server.stop()
            }
        }
    }

    private fun promoteToForeground() {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun onSupervisorState(state: SupervisorState) {
        statusText = when (state) {
            SupervisorState.Running -> "Web interface: http://${address()}:${ServerHolder.PORT}"
            SupervisorState.Stopped -> "Stopped"
            is SupervisorState.Retrying ->
                "Port ${ServerHolder.PORT} is not available. Retry ${state.attempt} in ${state.delaySeconds} s"
            is SupervisorState.Failed -> "The web server could not start. It tries again every minute."
        }
        if (destroyed) return
        try {
            getSystemService(NotificationManager::class.java)?.notify(NOTIFICATION_ID, buildNotification())
        } catch (e: Exception) {
            Log.w(tag, "Could not update the notification", e)
        }
    }

    private fun address(): String = try {
        LocalAddress.get(this).toString()
    } catch (e: Exception) {
        "this device"
    }

    private fun buildNotification(): Notification {
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Stream Viewer")
            .setContentText(statusText)
            .setContentIntent(open)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun createChannel() {
        val channel = NotificationChannel(CHANNEL_ID, "Web server", NotificationManager.IMPORTANCE_LOW)
        channel.description = "Shows that the Stream Viewer web server is running"
        getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
    }

    /** A command was kept because no screen is open. Android 10+ may refuse a start from here. */
    private fun requestDisplay() {
        handler.post {
            try {
                startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (e: Exception) {
                Log.w(tag, "Could not open the screen from the background", e)
            }
        }
    }

    companion object {
        private const val CHANNEL_ID = "stream_viewer_server"
        private const val NOTIFICATION_ID = 9090
        private const val CHECK_INTERVAL_MS = 60_000L
    }
}
