package com.tpn.streamviewer.service

import com.tpn.streamviewer.AndroidWebServer

/** The running server and the link to the screen, shared by the service and the Activity. */
object ServerHolder {
    /** The port is fixed. A busy port is retried with backoff, never replaced by another one. */
    const val PORT = 9090

    @Volatile
    var server: AndroidWebServer? = null

    val display = DisplayBridge()
}
