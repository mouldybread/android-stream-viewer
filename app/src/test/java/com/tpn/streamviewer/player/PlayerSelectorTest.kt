package com.tpn.streamviewer.player

import org.junit.Assert.assertEquals
import org.junit.Test

class PlayerSelectorTest {
    private var clock = 0L
    private val selector = PlayerSelector(now = { clock }, rememberMs = 1_000L, maxFailures = 3)

    @Test
    fun usesTheGlobalDefaultWhenThereIsNoOverride() {
        assertEquals(PlayerKind.MEDIA3, selector.choose("cam1"))
        selector.globalDefault = PlayerKind.WEBVIEW
        assertEquals(PlayerKind.WEBVIEW, selector.choose("cam1"))
    }

    @Test
    fun aCameraOverrideBeatsTheGlobalDefault() {
        selector.globalDefault = PlayerKind.MEDIA3
        assertEquals(PlayerKind.WEBVIEW, selector.choose("cam1", PlayerKind.WEBVIEW))
        selector.globalDefault = PlayerKind.WEBVIEW
        assertEquals(PlayerKind.MEDIA3, selector.choose("cam1", PlayerKind.MEDIA3))
    }

    @Test
    fun fallsBackAfterRepeatedFailuresAndNotBefore() {
        selector.globalDefault = PlayerKind.MEDIA3
        assertEquals(PlayerKind.MEDIA3, selector.reportFailure("cam1", PlayerKind.MEDIA3))
        assertEquals(PlayerKind.MEDIA3, selector.reportFailure("cam1", PlayerKind.MEDIA3))
        assertEquals(PlayerKind.WEBVIEW, selector.reportFailure("cam1", PlayerKind.MEDIA3))
        assertEquals(PlayerKind.WEBVIEW, selector.choose("cam1"))
    }

    @Test
    fun theFallbackIsPerCamera() {
        selector.globalDefault = PlayerKind.MEDIA3
        repeat(3) { selector.reportFailure("cam1", PlayerKind.MEDIA3) }
        assertEquals(PlayerKind.WEBVIEW, selector.choose("cam1"))
        assertEquals(PlayerKind.MEDIA3, selector.choose("cam2"))
    }

    @Test
    fun theSkippedPlayerIsTriedAgainAfterTheMemoryExpires() {
        selector.globalDefault = PlayerKind.MEDIA3
        repeat(3) { selector.reportFailure("cam1", PlayerKind.MEDIA3) }
        clock = 999L
        assertEquals(PlayerKind.WEBVIEW, selector.choose("cam1"))
        clock = 1_001L
        assertEquals(PlayerKind.MEDIA3, selector.choose("cam1"))
    }

    @Test
    fun aSuccessForgetsEarlierFailures() {
        selector.globalDefault = PlayerKind.MEDIA3
        selector.reportFailure("cam1", PlayerKind.MEDIA3)
        selector.reportFailure("cam1", PlayerKind.MEDIA3)
        selector.reportSuccess("cam1", PlayerKind.MEDIA3)
        selector.reportFailure("cam1", PlayerKind.MEDIA3)
        selector.reportFailure("cam1", PlayerKind.MEDIA3)
        assertEquals(PlayerKind.MEDIA3, selector.choose("cam1"))
    }

    @Test
    fun theWebViewIsNeverSkippedSoACameraAlwaysHasAPlayer() {
        selector.globalDefault = PlayerKind.WEBVIEW
        repeat(10) { selector.reportFailure("cam1", PlayerKind.WEBVIEW) }
        assertEquals(PlayerKind.WEBVIEW, selector.choose("cam1"))
    }

    @Test
    fun aFailingFallbackDoesNotLoopBackToTheFirstPlayerEarly() {
        selector.globalDefault = PlayerKind.MEDIA3
        repeat(3) { selector.reportFailure("cam1", PlayerKind.MEDIA3) }
        repeat(5) { selector.reportFailure("cam1", PlayerKind.WEBVIEW) }
        assertEquals(PlayerKind.WEBVIEW, selector.choose("cam1"))
    }
}
