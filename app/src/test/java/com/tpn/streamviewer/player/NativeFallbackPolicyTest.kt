package com.tpn.streamviewer.player

import org.junit.Assert.assertEquals
import org.junit.Test

/** The selector setting NativePlayback uses: one exhausted start sequence is enough to fall back. */
class NativeFallbackPolicyTest {
    private var clock = 0L
    private val selector = PlayerSelector(now = { clock }, rememberMs = 1_000L, maxFailures = 1)

    @Test
    fun oneFailureSendsTheCameraToTheWebView() {
        selector.globalDefault = PlayerKind.MEDIA3
        assertEquals(PlayerKind.MEDIA3, selector.choose("cam1"))
        assertEquals(PlayerKind.WEBVIEW, selector.reportFailure("cam1", PlayerKind.MEDIA3))
        assertEquals(PlayerKind.WEBVIEW, selector.choose("cam1"))
        assertEquals(PlayerKind.MEDIA3, selector.choose("cam2"))
    }

    @Test
    fun theNativePlayerIsTriedAgainLater() {
        selector.globalDefault = PlayerKind.MEDIA3
        selector.reportFailure("cam1", PlayerKind.MEDIA3)
        clock = 1_001L
        assertEquals(PlayerKind.MEDIA3, selector.choose("cam1"))
    }

    @Test
    fun aWebViewDefaultNeverUsesTheNativePlayer() {
        selector.globalDefault = PlayerKind.WEBVIEW
        assertEquals(PlayerKind.WEBVIEW, selector.choose("cam1"))
    }
}
