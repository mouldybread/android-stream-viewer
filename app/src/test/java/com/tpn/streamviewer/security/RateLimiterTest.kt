package com.tpn.streamviewer.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RateLimiterTest {
    private var now = 1_000_000L
    private val limiter = RateLimiter { now }

    private fun fail(address: String, times: Int) {
        repeat(times) { limiter.recordFailure(address) }
    }

    @Test
    fun fourWrongCodesDoNotLockButFiveLockForSixtySeconds() {
        fail("a", 4)
        assertEquals(0, limiter.retryAfterSeconds("a"))
        fail("a", 1)
        assertEquals(60, limiter.retryAfterSeconds("a"))
    }

    @Test
    fun theLockCountsDownAndEnds() {
        fail("a", 5)
        now += 30_000L
        assertEquals(30, limiter.retryAfterSeconds("a"))
        now += 30_000L
        assertEquals(0, limiter.retryAfterSeconds("a"))
    }

    @Test
    fun eachLockDoublesUpToAnHour() {
        val expected = listOf(60, 120, 240, 480, 960, 1920, 3600, 3600)
        for (seconds in expected) {
            fail("a", 5)
            assertEquals(seconds, limiter.retryAfterSeconds("a"))
            // Let the lock end and the global window clear before the next round.
            now += seconds * 1000L + 11 * 60_000L
        }
    }

    @Test
    fun oneAddressLockDoesNotBlockAnother() {
        fail("a", 5)
        assertTrue(limiter.retryAfterSeconds("a") > 0)
        assertEquals(0, limiter.retryAfterSeconds("b"))
    }

    @Test
    fun successClearsTheFailureCount() {
        fail("a", 4)
        limiter.recordSuccess("a")
        fail("a", 4)
        assertEquals(0, limiter.retryAfterSeconds("a"))
    }

    @Test
    fun twentyWrongCodesInTenMinutesBlockEveryAddress() {
        for (i in 1..20) {
            limiter.recordFailure("address-$i")
        }
        val wait = limiter.retryAfterSeconds("somebody-else")
        assertTrue(wait in 1..600)
        now += 10 * 60_000L + 1_000L
        assertEquals(0, limiter.retryAfterSeconds("somebody-else"))
    }

    @Test
    fun nineteenWrongCodesDoNotTripTheGlobalLimit() {
        for (i in 1..19) {
            limiter.recordFailure("address-$i")
        }
        assertEquals(0, limiter.retryAfterSeconds("somebody-else"))
    }
}
