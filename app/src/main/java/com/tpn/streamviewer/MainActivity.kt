package com.tpn.streamviewer

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.SharedPreferences
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.KeyEvent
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
import androidx.core.content.edit
import androidx.core.view.WindowCompat
import com.tpn.streamviewer.burnin.BurnInController
import com.tpn.streamviewer.data.CameraStore
import com.tpn.streamviewer.launch.LaunchIntentHandler
import com.tpn.streamviewer.player.PlaceholderScreen
import com.tpn.streamviewer.player.PlaybackStopper
import com.tpn.streamviewer.player.PlayerController
import com.tpn.streamviewer.player.PlayerState
import com.tpn.streamviewer.player.StreamPageBridge
import com.tpn.streamviewer.security.AccessCodeScreen
import com.tpn.streamviewer.security.AccessControl
import com.tpn.streamviewer.security.PrefsSecretStore
import com.tpn.streamviewer.server.WebServerHost
import com.tpn.streamviewer.tour.TourController
import com.tpn.streamviewer.ui.AccessCodeOverlay

class MainActivity : AppCompatActivity() {
    private val tag = "StreamViewer"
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
    private lateinit var webHost: WebServerHost
    private lateinit var launchIntentHandler: LaunchIntentHandler
    private lateinit var accessOverlay: AccessCodeOverlay

    @SuppressLint("SetJavaScriptEnabled", "AddJavascriptInterface", "SetTextI18n")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        try {
            setContentView(R.layout.activity_main)

            webView = findViewById(R.id.webView)
            ipTextView = findViewById(R.id.ipTextView)
            statusOverlay = findViewById(R.id.statusOverlay)
            errorTextView = findViewById(R.id.errorTextView)

            webView.setBackgroundColor(Color.BLACK)

            if ((applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
                WebView.setWebContentsDebuggingEnabled(true)
            }

            cameraStore = CameraStore(applicationContext)
            playerState = PlayerState()
            placeholder = PlaceholderScreen(this, webView, ipTextView) { webHost.currentPort }
            player = PlayerController(
                this,
                webView,
                statusOverlay,
                errorTextView,
                ipTextView,
                playerState,
                { webHost.webServer },
                { burnIn.burnInBlankActive }
            )
            tour = TourController(this, player, playerState) { webHost.webServer }
            burnIn = BurnInController(
                this,
                webView,
                { webHost.webServer },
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
                { webHost.webServer },
                { burnIn.burnInBlankActive }
            )
            webHost = WebServerHost(
                this,
                cameraStore,
                player,
                tour,
                burnIn,
                placeholder,
                playerState,
                ipTextView,
                stopper
            )
            launchIntentHandler = LaunchIntentHandler(
                this,
                cameraStore,
                playerState,
                player
            ) { webHost.webServer }

            // The server and this screen read the same preferences file, so they always agree on the code.
            val secrets = PrefsSecretStore(applicationContext)
            accessOverlay = AccessCodeOverlay(this, AccessCodeScreen(AccessControl(secrets), secrets)) {
                webHost.currentPort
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
                        webHost.webServer?.addLog(logMsg)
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
                    { webHost.webServer },
                    { player.recoverWithFullReload() }
                ),
                "AndroidInterface"
            )

            webHost.startWebServer()

            // A launch intent is handled once, as soon as the server is up. After a rotation or
            // other recreation Android delivers the same intent again, so it is skipped then;
            // a new intent arrives through onNewIntent.
            if (savedInstanceState == null) {
                launchIntentHandler.handleIntent(intent)
            }

            val delay = if (isFirstRun) 2000L else 1000L

            Handler(Looper.getMainLooper()).postDelayed({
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

            Handler(Looper.getMainLooper()).postDelayed({
                burnIn.startBurnInProtection()
            }, 5000)

            // On the very first launch the access code opens on its own; later it opens on a long press of select.
            Handler(Looper.getMainLooper()).postDelayed({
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

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        launchIntentHandler.handleIntent(intent)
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
        } catch (e: Exception) {
            Log.e(tag, "Error in onPause", e)
        }
    }

    override fun onResume() {
        super.onResume()
        try {
            webView.onResume()
            webView.resumeTimers()
        } catch (e: Exception) {
            Log.e(tag, "Error in onResume", e)
        }
    }

    override fun onDestroy() {
        try {
            if (::accessOverlay.isInitialized) accessOverlay.release()
            player.cancelScheduledPlayAndReload()
            webHost.stop()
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
}
