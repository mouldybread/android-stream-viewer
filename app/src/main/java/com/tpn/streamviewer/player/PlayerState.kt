package com.tpn.streamviewer.player

/** Playback state that MainActivity kept in private fields, shared by the player classes. */
class PlayerState {
    var currentGo2rtcUrl: String = ""
    var currentStreamName: String = ""
    var currentProtocol: String = "mse"
    var pendingPlayRequest = false
    var lastStreamActivity = 0L
    var lastErrorRecoveryTime = 0L
}
