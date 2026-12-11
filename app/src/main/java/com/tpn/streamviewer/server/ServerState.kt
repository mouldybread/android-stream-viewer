package com.tpn.streamviewer.server

import android.content.Context
import android.content.SharedPreferences
import com.tpn.streamviewer.player.PlaybackMetrics
import com.tpn.streamviewer.player.PlayerSettings

/** Mutable state that AndroidWebServer kept in private fields, shared by the handler classes. */
internal class ServerState(context: Context) {
    val appPrefs: SharedPreferences =
        context.getSharedPreferences("app_prefs", Context.MODE_PRIVATE)
    val streamPrefs: SharedPreferences =
        context.getSharedPreferences("stream_settings", Context.MODE_PRIVATE)

    /** The saved player and low-power settings (kept in the stream settings file). */
    val playerSettings: PlayerSettings = PlayerSettings(streamPrefs)

    @Volatile
    var go2rtcServerUrl: String = ""

    @Volatile
    var currentStreamName: String? = null

    @Volatile
    var currentProtocol: String? = null

    @Volatile
    var defaultStreamName: String? = null

    var burnInProtectionCallback: ((Boolean) -> Unit)? = null

    /** The tour state lives in the screen, so the server reads it from there. */
    @Volatile
    var tourActiveProvider: (() -> Boolean)? = null

    @Volatile
    var displayAttachedProvider: (() -> Boolean)? = null

    /** What the player on the screen reports. Null while no screen has set it. */
    @Volatile
    var playbackMetricsProvider: (() -> PlaybackMetrics)? = null

    fun isTourActive(): Boolean = tourActiveProvider?.invoke() ?: false

    fun isDisplayAttached(): Boolean = displayAttachedProvider?.invoke() ?: false

    fun playbackMetrics(): PlaybackMetrics = playbackMetricsProvider?.invoke() ?: PlaybackMetrics.NONE
}
