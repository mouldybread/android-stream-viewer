package com.tpn.streamviewer.player

/**
 * What a player can say about the picture it shows. A value the player cannot measure is null,
 * never a guess. [toMap] is the shape of the `playback` object in `GET /api/status`.
 */
data class PlaybackMetrics(
    val player: PlayerKind? = null,
    val droppedFrames: Long? = null,
    val totalFrames: Long? = null,
    val fps: Double? = null,
    val width: Int? = null,
    val height: Int? = null,
    val codec: String? = null,
    val transport: String? = null,
    val liveEdgeLagMs: Long? = null,
    val reconnects: Int = 0
) {
    fun toMap(): Map<String, Any?> = linkedMapOf(
        "player" to player?.id,
        "droppedFrames" to droppedFrames,
        "totalFrames" to totalFrames,
        "fps" to fps,
        "width" to width,
        "height" to height,
        "codec" to codec,
        "transport" to transport,
        "liveEdgeLagMs" to liveEdgeLagMs,
        "reconnects" to reconnects
    )

    companion object {
        val NONE = PlaybackMetrics()
    }
}
