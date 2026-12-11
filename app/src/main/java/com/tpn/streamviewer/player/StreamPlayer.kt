package com.tpn.streamviewer.player

/** What the screen asks a player to show. */
data class PlayRequest(
    val go2rtcUrl: String,
    val streamName: String,
    val protocol: String,
    val lowPower: Boolean = false
)

/** Where a player is in its life, reported to whoever owns it. */
enum class PlayerPhase { IDLE, CONNECTING, PLAYING, BACKOFF, FAILED }

interface StreamPlayerListener {
    fun onPhase(kind: PlayerKind, phase: PlayerPhase)
}

/**
 * One way of showing a camera. The screen, the tour, the burn-in blank and the stop command talk
 * to this interface only, so none of them knows which player runs. All methods are called on the
 * main thread.
 */
interface StreamPlayer {
    val kind: PlayerKind

    var listener: StreamPlayerListener?

    /** Shows [request]. Replaces whatever plays now. */
    fun start(request: PlayRequest)

    /** Stops the picture and frees the decoder. The player can be started again. */
    fun stop()

    /** Frees everything. The player is not used afterwards. */
    fun release()

    fun metrics(): PlaybackMetrics
}
