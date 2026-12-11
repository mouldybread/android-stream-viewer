package com.tpn.streamviewer.player

/** Playback state that MainActivity kept in private fields, shared by the player classes. */
class PlayerState {
    var currentGo2rtcUrl: String = ""
    var currentStreamName: String = ""
    var currentProtocol: String = "mse"
    var pendingPlayRequest = false
    var lastStreamActivity = 0L
    var lastErrorRecoveryTime = 0L

    /** The latest metrics the stream page sent. Written from the WebView's JavaScript thread. */
    @Volatile
    var webMetrics: PlaybackMetrics = PlaybackMetrics.NONE

    /**
     * When the stream page last said it was connecting or backing off, or 0 while it plays. The
     * page retries by itself, so the app's watchdog leaves it alone for a while (see
     * [StreamHealthMonitor]).
     */
    @Volatile
    var pageRecoveringSince = 0L
}
