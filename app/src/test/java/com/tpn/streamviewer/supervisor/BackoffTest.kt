package com.tpn.streamviewer.supervisor

import org.junit.Assert.assertEquals
import org.junit.Test

class BackoffTest {
    @Test
    fun delaysDoubleThenLevelOff() {
        val backoff = Backoff()
        val seconds = (1..7).map { backoff.nextDelayMs() / 1000L }
        assertEquals(listOf(5L, 10L, 20L, 40L, 80L, 80L, 80L), seconds)
    }

    @Test
    fun resetStartsOver() {
        val backoff = Backoff()
        backoff.nextDelayMs()
        backoff.nextDelayMs()
        assertEquals(2, backoff.attempts)
        backoff.reset()
        assertEquals(0, backoff.attempts)
        assertEquals(5_000L, backoff.nextDelayMs())
    }

    @Test
    fun attemptsStopCountingAtTheLastStep() {
        val backoff = Backoff()
        repeat(20) { backoff.nextDelayMs() }
        assertEquals(5, backoff.attempts)
    }
}
