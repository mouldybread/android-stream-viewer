package com.tpn.streamviewer.server

import android.content.Context
import android.content.SharedPreferences

/** Mutable state that AndroidWebServer kept in private fields, shared by the handler classes. */
internal class ServerState(context: Context) {
    val appPrefs: SharedPreferences =
        context.getSharedPreferences("app_prefs", Context.MODE_PRIVATE)
    val streamPrefs: SharedPreferences =
        context.getSharedPreferences("stream_settings", Context.MODE_PRIVATE)

    @Volatile
    var go2rtcServerUrl: String = ""

    @Volatile
    var currentStreamName: String? = null

    @Volatile
    var currentProtocol: String? = null

    @Volatile
    var tourRunning: Boolean = false

    @Volatile
    var defaultStreamName: String? = null

    var burnInProtectionCallback: ((Boolean) -> Unit)? = null
}
