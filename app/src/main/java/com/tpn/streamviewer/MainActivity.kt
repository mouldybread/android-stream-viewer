package com.tpn.streamviewer

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.KeyEvent
import android.view.SurfaceView
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.view.WindowCompat
import com.tpn.streamviewer.burnin.BurnInController
import com.tpn.streamviewer.data.CameraStore
import com.tpn.streamviewer.launch.DebugExtras
import com.tpn.streamviewer.launch.LaunchIntentHandler
import com.tpn.streamviewer.player.NativePlayback
import com.tpn.streamviewer.player.PlaceholderScreen
import com.tpn.streamviewer.player.PlaybackStopper
import com.tpn.streamviewer.player.PlayerController
import com.tpn.streamviewer.player.PlayerSettings
import com.tpn.streamviewer.player.PlayerState
import com.tpn.streamviewer.player.StreamPageBridge
import com.tpn.streamviewer.security.AccessCodeScreen
import com.tpn.streamviewer.security.AccessControl
import com.tpn.streamviewer.security.PrefsSecretStore
import com.tpn.streamviewer.service.ActivityDisplay
import com.tpn.streamviewer.service.ServerHolder
import com.tpn.streamviewer.service.StreamViewerService
import com.tpn.streamviewer.tour.TourController
import com.tpn.streamviewer.ui.AccessCodeOverlay

/**
 * The screen. The web server is owned by [StreamViewerService]; this Activity attaches itself to
 * [ServerHolder.display] while it is open and detaches when it is destroyed.
 */
class MainActivity : AppCompatActivity() {
    private val tag = "StreamViewer"
    private val mainHandler = Handler(Looper.getMainLooper())
    private lateinit var webView: WebView
    private lateinit var ipTextView: TextView
    private lateinit var statusOverlay: FrameLayout
    private lateinit var errorTextView: TextView
    private lateinit var prefs: SharedPreferences
    private var isFirstRun = true

    private lateinit var cameraStore: CameraStore
    private lateinit var playerState: PlayerState
    private lateinit var placeholder: PlaceholderScreen
    private lateinit var player: PlayerController
    private lateinit var tour: TourController
    private lateinit var burnIn: BurnInController
    private lateinit var launchIntentHandler: LaunchIntentHandler
    private lateinit var accessOverlay: AccessCodeOverlay
    private var display: ActivityDisplay? = null

    @SuppressLint("SetJavaScriptEnabled", "AddJavascriptInterface", "SetTextI18n")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        try {
            setContentView(R.layout.activity_main)

            webView = findViewById(R.id.webView)
            ipTextView = findViewById(R.id.ipTextView)
            statusOverlay = findViewById(R.id.statusOverlay)
            errorTextView = findViewById(R.id.errorTextView)
            val nativeSurface: SurfaceView = findViewById(R.id.nativeSurface)

            webView.setBackgroundColor(Color.BLACK)

            if ((applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
                WebView.setWebContentsDebuggingEnabled(true)
            }

            cameraStore = CameraStore(applicationContext)
            playerState = PlayerState()
            placeholder = PlaceholderScreen(this, webView, ipTextView) { ServerHolder.PORT }
            // The player settings share the stream settings file with the server.
            val playerSettings = PlayerSettings(getSharedPreferences("stream_settings", Context.MODE_PRIVATE))
            val nativePlayback = NativePlayback(
                this,
                webView,
                nativeSurface,
                statusOverlay,
                playerState,
                playerSettings
            ) { ServerHolder.server }
            player = PlayerController(
                this,
                webView,
                statusOverlay,
                errorTextView,
                ipTextView,
                playerState,
                nativePlayback,
                { ServerHolder.server },
                { burnIn.burnInBlankActive }
            )
            tour = TourController(this, player, playerState) { ServerHolder.server }
            burnIn = BurnInController(
                this,
                webView,
                { ServerHolder.server },
                playerState,
                player,
                placeholder
            ) { tour.tourActive }
            val stopper = PlaybackStopper(
                tour,
                player,
                playerState,
                statusOverlay,
                errorTextView,
                placeholder,
                { ServerHolder.server },
                { burnIn.burnInBlankActive }
            )
            launchIntentHandler = LaunchIntentHandler(
                this,
                cameraStore,
                playerState,
                player
            ) { ServerHolder.server }

            // The server and this screen read the same preferences file, so they always agree on the code.
            val secrets = PrefsSecretStore(applicationContext)
            accessOverlay = AccessCodeOverlay(this, AccessCodeScreen(AccessControl(secrets), secrets)) {
                ServerHolder.PORT
            }

            prefs = getSharedPreferences("app_prefs", Context.MODE_PRIVATE)
            isFirstRun = !prefs.getBoolean("initialized", false)

            hideSystemUI()

            webView.settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                mediaPlaybackRequiresUserGesture = false
                mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                cacheMode = WebSettings.LOAD_NO_CACHE
                allowFileAccess = false
                allowContentAccess = false
                @Suppress("DEPRECATION")
                allowFileAccessFromFileURLs = false
                @Suppress("DEPRECATION")
                allowUniversalAccessFromFileURLs = false
            }

            webView.webChromeClient = object : WebChromeClient() {
                override fun onConsoleMessage(consoleMessage: ConsoleMessage): Boolean {
                    try {
                        val logMsg = "[${consoleMessage.sourceId()}:${consoleMessage.lineNumber()}] ${consoleMessage.message()}"
                        when (consoleMessage.messageLevel()) {
                            ConsoleMessage.MessageLevel.ERROR -> Log.e(tag, "JS: $logMsg")
                            ConsoleMessage.MessageLevel.WARNING -> Log.w(tag, "JS: $logMsg")
                            else -> Log.d(tag, "JS: $logMsg")
                        }
                        ServerHolder.server?.addLog(logMsg)
                    } catch (e: Exception) {
                        Log.e(tag, "Error logging console message", e)
                    }
                    return true
                }
            }

            webView.addJavascriptInterface(
                StreamPageBridge(
                    this,
                    playerState,
                    webView,
                    statusOverlay,
                    { ServerHolder.server },
                    { player.recoverWithFullReload() }
                ),
                "AndroidInterface"
            )

            // The service owns the web server. Starting it again while it runs only reconciles.
            ContextCompat.startForegroundService(this, Intent(this, StreamViewerService::class.java))
            requestNotificationPermission()
            ipTextView.text = ""

            // Attaching replays a play or tour command that arrived while no screen was open.
            val attached = ActivityDisplay(this, player, tour, stopper, burnIn)
            display = attached
            ServerHolder.display.attach(attached)

            // A launch intent is handled once. After a rotation or other recreation Android delivers
            // the same intent again, so it is skipped then; a new intent arrives in onNewIntent.
            if (savedInstanceState == null) {
                launchIntentHandler.handleIntent(intent)
                applyDebugExtras(intent)
            }

            val delay = if (isFirstRun) 2000L else 1000L

            mainHandler.postDelayed({
                try {
                    if (!playerState.pendingPlayRequest && playerState.currentStreamName.isEmpty()) {
                        Log.d(tag, "Loading placeholder screen...")
                        placeholder.show()
                    } else {
                        Log.d(tag, "Skipping placeholder - play request already in progress")
                    }

                    if (isFirstRun) {
                        synchronized(prefs) {
                            prefs.edit { putBoolean("initialized", true) }
                        }
                        Log.d(tag, "First run initialization complete")
                    }
                } catch (e: Exception) {
                    Log.e(tag, "Error showing placeholder", e)
                }
            }, delay)

            mainHandler.postDelayed({
                burnIn.startBurnInProtection()
            }, 5000)

            // On the very first launch the access code opens on its own; later it opens on a long press of select.
            mainHandler.postDelayed({
                try {
                    accessOverlay.showIfFirstLaunch()
                } catch (e: Exception) {
                    Log.e(tag, "Error showing the access code", e)
                }
            }, 1500)

        } catch (e: Exception) {
            Log.e(tag, "CRITICAL ERROR in onCreate", e)
            Toast.makeText(this, "Startup error: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    /** Test-only launch extras. A release build ignores them (see DebugExtras). */
    private fun applyDebugExtras(intent: Intent?) {
        DebugExtras.burnInTimings(intent)?.let {
            burnIn.overrideTimingsForDebug(it.intervalSeconds, it.durationSeconds)
        }
    }

    /** Android 13 and later hide the service notification until this is granted. The server still runs. */
    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT < 33) return
        val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        if (granted || prefs.getBoolean(KEY_ASKED_NOTIFICATIONS, false)) return
        prefs.edit { putBoolean(KEY_ASKED_NOTIFICATIONS, true) }
        ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_NOTIFICATIONS)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_NOTIFICATIONS && grantResults.firstOrNull() != PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(
                this,
                "The server notification is hidden. The web server keeps running.",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        launchIntentHandler.handleIntent(intent)
        applyDebugExtras(intent)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (::accessOverlay.isInitialized && accessOverlay.onKey(event)) return true
        return super.dispatchKeyEvent(event)
    }

    @Suppress("DEPRECATION")
    private fun hideSystemUI() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            WindowCompat.setDecorFitsSystemWindows(window, false)
            window.insetsController?.let { controller ->
                controller.hide(WindowInsets.Type.systemBars())
                controller.systemBarsBehavior =
                    WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            window.decorView.systemUiVisibility = (
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                            or View.SYSTEM_UI_FLAG_FULLSCREEN
                            or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                            or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                            or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                            or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    )
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemUI()
    }

    override fun onPause() {
        super.onPause()
        try {
            webView.onPause()
            webView.pauseTimers()
            player.suspendPlayback()
        } catch (e: Exception) {
            Log.e(tag, "Error in onPause", e)
        }
    }

    override fun onResume() {
        super.onResume()
        try {
            webView.onResume()
            webView.resumeTimers()
            player.resumePlayback()
        } catch (e: Exception) {
            Log.e(tag, "Error in onResume", e)
        }
    }

    override fun onDestroy() {
        try {
            // Nothing is playing once the screen is gone, so the server must not say it is.
            display?.let { ServerHolder.display.detach(it) }
            display = null
            ServerHolder.server?.updatePlaybackState(null, null)
            ServerHolder.server?.setPlaybackMetricsProvider(null)

            mainHandler.removeCallbacksAndMessages(null)
            if (::accessOverlay.isInitialized) accessOverlay.release()
            player.cancelScheduledPlayAndReload()
            player.releaseNative()
            tour.release()
            burnIn.release()
            player.stopHealthMonitoring()

            webView.apply {
                stopLoading()
                loadUrl("about:blank")
                removeAllViews()
                destroy()
            }
        } catch (e: Exception) {
            Log.e(tag, "Error in onDestroy", e)
        } finally {
            super.onDestroy()
        }
    }

    companion object {
        private const val REQUEST_NOTIFICATIONS = 1001
        private const val KEY_ASKED_NOTIFICATIONS = "asked_notifications"
    }
}
