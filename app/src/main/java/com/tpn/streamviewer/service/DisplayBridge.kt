package com.tpn.streamviewer.service

import com.tpn.streamviewer.CameraConfig

/** What the web server asks of the screen. MainActivity supplies it while it is open. */
interface Display {
    val tourActive: Boolean
    fun playStream(go2rtcUrl: String, streamName: String, protocol: String)
    fun startTour(cameras: List<CameraConfig>, duration: Int)
    fun stopTour()
    fun stopPlayback()
    fun setBurnIn(enabled: Boolean)

    /** A web server has just started: tell it what the screen is playing. */
    fun publishState() {}
}

/**
 * Connects the web server (owned by the service, alive without the screen) to the screen (owned
 * by the Activity). When no screen is attached a play or tour command is kept, the newest one
 * wins, and runs when a screen attaches. [play] and [startTour] return true when the command went
 * to a screen and false when it was kept, so the API can answer 202 instead of 200.
 */
class DisplayBridge {
    private sealed class Pending {
        class Play(val url: String, val streamName: String, val protocol: String) : Pending()
        class Tour(val cameras: List<CameraConfig>, val duration: Int) : Pending()
    }

    private val lock = Any()
    private var display: Display? = null
    private var pending: Pending? = null

    /** Called when a command is kept; the service tries to bring the screen up. */
    @Volatile
    var onNeedDisplay: () -> Unit = {}

    val attached: Boolean get() = synchronized(lock) { display != null }

    val tourActive: Boolean
        get() = synchronized(lock) { display?.tourActive ?: (pending is Pending.Tour) }

    fun attach(next: Display) {
        val replay: Pending?
        synchronized(lock) {
            display = next
            replay = pending
            pending = null
        }
        when (replay) {
            is Pending.Play -> next.playStream(replay.url, replay.streamName, replay.protocol)
            is Pending.Tour -> next.startTour(replay.cameras, replay.duration)
            null -> Unit
        }
    }

    /** Detaches only the screen that is attached, so a late detach cannot remove a newer one. */
    fun detach(old: Display) {
        synchronized(lock) {
            if (display === old) display = null
        }
    }

    /**
     * The service built a web server. A screen that started a stream before the server existed (a
     * launch intent on a cold start) tells the new server what is playing.
     */
    fun serverStarted() {
        val target = synchronized(lock) { display }
        target?.publishState()
    }

    fun play(go2rtcUrl: String, streamName: String, protocol: String): Boolean {
        val target = synchronized(lock) {
            display ?: run {
                pending = Pending.Play(go2rtcUrl, streamName, protocol)
                null
            }
        }
        if (target == null) {
            onNeedDisplay()
            return false
        }
        target.playStream(go2rtcUrl, streamName, protocol)
        return true
    }

    fun startTour(cameras: List<CameraConfig>, duration: Int): Boolean {
        val target = synchronized(lock) {
            display ?: run {
                pending = Pending.Tour(cameras, duration)
                null
            }
        }
        if (target == null) {
            onNeedDisplay()
            return false
        }
        target.startTour(cameras, duration)
        return true
    }

    fun stopTour() {
        val target = synchronized(lock) {
            if (display == null && pending is Pending.Tour) pending = null
            display
        }
        target?.stopTour()
    }

    fun stopPlayback() {
        val target = synchronized(lock) {
            if (display == null) pending = null
            display
        }
        target?.stopPlayback()
    }

    fun setBurnIn(enabled: Boolean) {
        val target = synchronized(lock) { display }
        target?.setBurnIn(enabled)
    }
}
