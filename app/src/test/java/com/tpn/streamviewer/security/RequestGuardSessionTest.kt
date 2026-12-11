package com.tpn.streamviewer.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RequestGuardSessionTest {
    private val access = AccessControl(MemorySecretStore())
    private val limiter = RateLimiter { 1_000_000L }
    private val guard = RequestGuard(access, limiter, 9090, { setOf("192.168.1.50") })
    private val peer = "192.168.1.10"

    private fun req(headers: Map<String, String>): RequestInfo {
        val all = HashMap<String, String>()
        all["host"] = "192.168.1.50:9090"
        all.putAll(headers)
        return RequestInfo("GET", "/api/status", all, peer)
    }

    private fun cookie(token: String): Map<String, String> = mapOf("cookie" to "sv_session=$token")

    private fun status(result: GuardResult): Int {
        assertTrue("expected a rejection", result is GuardResult.Reject)
        return (result as GuardResult.Reject).status
    }

    @Test
    fun validSessionStillWorksWhileTheAddressIsLocked() {
        val token = access.createSession()
        repeat(5) { limiter.recordFailure(peer) }
        assertTrue(limiter.retryAfterSeconds(peer) > 0)
        assertTrue(guard.check(req(cookie(token))) is GuardResult.Allow)
    }

    @Test
    fun validSessionStillWorksDuringTheGlobalLimit() {
        val token = access.createSession()
        for (i in 1..20) {
            limiter.recordFailure("address-$i")
        }
        assertTrue(limiter.retryAfterSeconds(peer) > 0)
        assertTrue(guard.check(req(cookie(token))) is GuardResult.Allow)
    }

    @Test
    fun lockedAddressWithoutASessionStillGets429() {
        repeat(5) { limiter.recordFailure(peer) }
        assertEquals(429, status(guard.check(req(emptyMap()))))
        assertEquals(429, status(guard.check(req(mapOf("x-access-code" to access.currentCode())))))
    }

    @Test
    fun lockedAddressWithAnInvalidSessionGets429() {
        repeat(5) { limiter.recordFailure(peer) }
        assertEquals(429, status(guard.check(req(cookie("0".repeat(64))))))
    }
}
