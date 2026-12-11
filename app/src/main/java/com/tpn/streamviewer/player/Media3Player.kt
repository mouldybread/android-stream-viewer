package com.tpn.streamviewer.player

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.SurfaceView
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.rtsp.RtspMediaSource
import com.tpn.streamviewer.supervisor.Backoff

/**
 * Shows a camera with Media3 (ExoPlayer) over RTSP from go2rtc, on a [SurfaceView]. Audio is off.
 *
 * A failed start or a dropped stream is retried with the shared backoff (5, 10, 20 s). After
 * [MAX_START_FAILURES] failures in a row the player reports [PlayerPhase.FAILED] and stops, so the
 * owner can fall back to another player. Seeing a picture resets the count.
 *
 * All methods run on the main thread. [metrics] may be called from any thread: it returns a
 * snapshot that is refreshed on the main thread.
 */
@OptIn(UnstableApi::class)
class Media3Player(
    private val context: Context,
    private val surface: SurfaceView,
    private val rtspPort: () -> Int = { RtspUrl.DEFAULT_PORT }
) : StreamPlayer {
    override val kind: PlayerKind = PlayerKind.MEDIA3
    override var listener: StreamPlayerListener? = null

    private val tag = "Media3Player"
    private val main = Handler(Looper.getMainLooper())
    private val backoff = Backoff()

    private var exo: ExoPlayer? = null
    private var request: PlayRequest? = null
    private var phase = PlayerPhase.IDLE
    private var failures = 0
    private var reconnects = 0
    private var droppedFrames = 0L
    private var bufferingSince = 0L
    private var retryTask: Runnable? = null

    @Volatile
    private var snapshot = PlaybackMetrics(player = PlayerKind.MEDIA3)

    private val tick = object : Runnable {
        override fun run() {
            refreshMetrics()
            val since = bufferingSince
            if (since != 0L && SystemClock.elapsedRealtime() - since > STALL_MS && exo != null) {
                handleFailure("stalled")
            }
            main.postDelayed(this, TICK_MS)
        }
    }

    private val playerListener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            when (playbackState) {
                Player.STATE_READY -> onPlaying()
                Player.STATE_BUFFERING -> if (bufferingSince == 0L) bufferingSince = SystemClock.elapsedRealtime()
                Player.STATE_ENDED -> handleFailure("stream ended")
                else -> Unit
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            handleFailure(error.errorCodeName)
        }
    }

    private val analytics = object : AnalyticsListener {
        override fun onDroppedVideoFrames(
            eventTime: AnalyticsListener.EventTime,
            droppedFrames: Int,
            elapsedMs: Long
        ) {
            this@Media3Player.droppedFrames += droppedFrames.toLong()
        }
    }

    override fun start(request: PlayRequest) {
        stop()
        this.request = request
        main.postDelayed(tick, TICK_MS)
        open()
    }

    override fun stop() {
        retryTask?.let { main.removeCallbacks(it) }
        retryTask = null
        main.removeCallbacks(tick)
        closePlayer()
        request = null
        phase = PlayerPhase.IDLE
        failures = 0
        reconnects = 0
        droppedFrames = 0L
        bufferingSince = 0L
        backoff.reset()
        snapshot = PlaybackMetrics(player = PlayerKind.MEDIA3)
    }

    override fun release() {
        stop()
    }

    override fun metrics(): PlaybackMetrics = snapshot

    private fun open() {
        val current = request ?: return
        val url = RtspUrl.build(current.go2rtcUrl, current.streamName, rtspPort())
        if (url == null) {
            Log.e(tag, "No RTSP address for ${current.streamName}")
            setPhase(PlayerPhase.FAILED)
            return
        }

        closePlayer()
        setPhase(PlayerPhase.CONNECTING)
        bufferingSince = SystemClock.elapsedRealtime()

        // Small buffers keep the picture close to live; the values are tuned from measurements.
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(MIN_BUFFER_MS, MAX_BUFFER_MS, PLAYBACK_BUFFER_MS, REBUFFER_MS)
            .build()
        val player = ExoPlayer.Builder(context).setLoadControl(loadControl).build()
        player.setVideoSurfaceView(surface)
        player.volume = 0f
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
            .build()
        player.addListener(playerListener)
        player.addAnalyticsListener(analytics)

        val source = RtspMediaSource.Factory()
            .setForceUseRtpTcp(true)
            .setTimeoutMs(RTSP_TIMEOUT_MS)
            .createMediaSource(MediaItem.fromUri(url))
        player.setMediaSource(source)
        player.prepare()
        player.playWhenReady = true
        exo = player
    }

    private fun closePlayer() {
        val player = exo ?: return
        exo = null
        player.removeListener(playerListener)
        player.removeAnalyticsListener(analytics)
        player.clearVideoSurfaceView(surface)
        player.release()
    }

    private fun onPlaying() {
        bufferingSince = 0L
        if (phase != PlayerPhase.PLAYING) {
            failures = 0
            backoff.reset()
            setPhase(PlayerPhase.PLAYING)
        }
        refreshMetrics()
    }

    private fun handleFailure(reason: String) {
        Log.w(tag, "Media3 failure: $reason")
        closePlayer()
        bufferingSince = 0L
        failures++
        reconnects++
        if (failures >= MAX_START_FAILURES) {
            setPhase(PlayerPhase.FAILED)
            refreshMetrics()
            return
        }
        setPhase(PlayerPhase.BACKOFF)
        val task = Runnable {
            retryTask = null
            open()
        }
        retryTask = task
        main.postDelayed(task, backoff.nextDelayMs())
    }

    private fun setPhase(next: PlayerPhase) {
        phase = next
        listener?.onPhase(kind, next)
    }

    private fun refreshMetrics() {
        val player = exo
        val format = player?.videoFormat
        val offset = player?.currentLiveOffset
        snapshot = PlaybackMetrics(
            player = PlayerKind.MEDIA3,
            droppedFrames = droppedFrames,
            totalFrames = null,
            fps = format?.frameRate?.takeIf { it > 0f }?.toDouble(),
            width = format?.width?.takeIf { it > 0 },
            height = format?.height?.takeIf { it > 0 },
            codec = codecName(format?.sampleMimeType),
            transport = "rtp-tcp",
            liveEdgeLagMs = offset?.takeIf { it != C.TIME_UNSET },
            reconnects = reconnects
        )
    }

    private fun codecName(mime: String?): String? = when (mime) {
        null -> null
        MimeTypes.VIDEO_H264 -> "h264"
        MimeTypes.VIDEO_H265 -> "h265"
        else -> mime
    }

    companion object {
        const val MAX_START_FAILURES = 3
        private const val MIN_BUFFER_MS = 500
        private const val MAX_BUFFER_MS = 1500
        private const val PLAYBACK_BUFFER_MS = 250
        private const val REBUFFER_MS = 500
        private const val RTSP_TIMEOUT_MS = 5_000L
        private const val STALL_MS = 15_000L
        private const val TICK_MS = 2_000L
    }
}
