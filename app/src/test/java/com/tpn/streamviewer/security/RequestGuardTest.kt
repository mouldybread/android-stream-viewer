package com.tpn.streamviewer.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RequestGuardTest {
    private val store = MemorySecretStore()
    private val access = AccessControl(store)
    private var now = 1_000_000L
    private val limiter = RateLimiter { now }
    private val guard = RequestGuard(access, limiter, 9090, { setOf("192.168.1.50") })
    private val login = LoginService(access, limiter)

    private fun req(
        method: String = "GET",
        path: String = "/api/status",
        headers: Map<String, String> = emptyMap(),
        peer: String = "192.168.1.10",
        host: String = "192.168.1.50:9090"
    ): RequestInfo {
        val all = HashMap<String, String>()
        all["host"] = host
        all.putAll(headers)
        return RequestInfo(method, path, all, peer)
    }

    private fun reject(result: GuardResult): GuardResult.Reject {
        assertTrue("expected a rejection", result is GuardResult.Reject)
        return result as GuardResult.Reject
    }

    private fun withCode(): Map<String, String> = mapOf("x-access-code" to access.currentCode())

    @Test
    fun deviceAddressAndLoopbackHostsAreAllowed() {
        assertTrue(guard.check(req(path = "/api/health")) is GuardResult.Allow)
        assertTrue(guard.check(req(path = "/api/health", host = "127.0.0.1:9090")) is GuardResult.Allow)
        assertTrue(guard.check(req(path = "/api/health", host = "localhost:9090")) is GuardResult.Allow)
    }

    @Test
    fun otherHostsAreRefusedBeforeAnythingElse() {
        val hosts = listOf("evil.example.com:9090", "192.168.1.50:80", "192.168.1.50", "192.168.1.99:9090", "[::1]:9090")
        for (h in hosts) {
            assertEquals(h, 403, reject(guard.check(req(path = "/api/health", host = h))).status)
        }
        val missing = RequestInfo("GET", "/api/health", emptyMap(), "192.168.1.10")
        assertEquals(403, reject(guard.check(missing)).status)
    }

    @Test
    fun onlyGetHeadAndPostAreAllowed() {
        for (m in listOf("PUT", "DELETE", "OPTIONS", "PATCH", "TRACE")) {
            assertEquals(m, 405, reject(guard.check(req(method = m, headers = withCode()))).status)
        }
        assertTrue(guard.check(req(method = "HEAD", headers = withCode())) is GuardResult.Allow)
    }

    @Test
    fun postBodyRules() {
        val ok = req(method = "POST", headers = withCode() + mapOf("content-length" to "10"))
        assertTrue(guard.check(ok) is GuardResult.Allow)
        val empty = req(method = "POST", headers = withCode())
        assertTrue(guard.check(empty) is GuardResult.Allow)
        val chunked = req(method = "POST", headers = withCode() + mapOf("transfer-encoding" to "chunked"))
        assertEquals(411, reject(guard.check(chunked)).status)
        val big = req(method = "POST", headers = withCode() + mapOf("content-length" to "65537"))
        assertEquals(413, reject(guard.check(big)).status)
        val bad = req(method = "POST", headers = withCode() + mapOf("content-length" to "abc"))
        assertEquals(400, reject(guard.check(bad)).status)
        val negative = req(method = "POST", headers = withCode() + mapOf("content-length" to "-1"))
        assertEquals(400, reject(guard.check(negative)).status)
    }

    @Test
    fun oversizedBodyIsRefusedWithoutCountingAsAWrongCode() {
        val big = req(method = "POST", headers = mapOf("x-access-code" to "000000", "content-length" to "999999"))
        repeat(10) { assertEquals(413, reject(guard.check(big)).status) }
        assertEquals(0, limiter.retryAfterSeconds("192.168.1.10"))
    }

    @Test
    fun crossOriginPostIsRefusedButSameOriginAndScriptsAreAllowed() {
        val foreign = req(method = "POST", headers = withCode() + mapOf("origin" to "http://evil.example.com"))
        assertEquals(403, reject(guard.check(foreign)).status)
        val nullOrigin = req(method = "POST", headers = withCode() + mapOf("origin" to "null"))
        assertEquals(403, reject(guard.check(nullOrigin)).status)
        val foreignReferer = req(method = "POST", headers = withCode() + mapOf("referer" to "http://evil.example.com/page"))
        assertEquals(403, reject(guard.check(foreignReferer)).status)
        val same = req(method = "POST", headers = withCode() + mapOf("origin" to "http://192.168.1.50:9090"))
        assertTrue(guard.check(same) is GuardResult.Allow)
        val sameReferer = req(method = "POST", headers = withCode() + mapOf("referer" to "http://192.168.1.50:9090/index.html"))
        assertTrue(guard.check(sameReferer) is GuardResult.Allow)
        val script = req(method = "POST", headers = withCode())
        assertTrue(guard.check(script) is GuardResult.Allow)
    }

    @Test
    fun openRoutesNeedNoCredentials() {
        for (p in listOf("/api/health", "/login.html", "/login.js", "/style.css")) {
            assertTrue(p, guard.check(req(path = p)) is GuardResult.Allow)
        }
        assertTrue(guard.check(req(method = "POST", path = "/api/login")) is GuardResult.Allow)
    }

    @Test
    fun everyOtherRouteNeedsACredential() {
        for (p in listOf("/api/status", "/api/cameras", "/api/logs", "/app.js", "/stream.html", "/api/health/", "/login.html/../index.html")) {
            assertEquals(p, 401, reject(guard.check(req(path = p))).status)
        }
        assertEquals(401, reject(guard.check(req(method = "POST", path = "/api/health"))).status)
    }

    @Test
    fun browserPagesRedirectToTheLoginPage() {
        val r = reject(guard.check(req(path = "/")))
        assertEquals(302, r.status)
        assertEquals("/login.html", r.redirectTo)
        assertEquals(302, reject(guard.check(req(path = "/index.html"))).status)
    }

    @Test
    fun accessCodeHeaderWorksAndWrongCodeIs401() {
        assertTrue(guard.check(req(headers = withCode())) is GuardResult.Allow)
        assertEquals(401, reject(guard.check(req(headers = mapOf("x-access-code" to "nope")))).status)
    }

    @Test
    fun sessionCookieWorksUntilItIsRevoked() {
        val token = access.createSession()
        val cookie = mapOf("cookie" to "theme=dark; sv_session=$token; other=1")
        assertTrue(guard.check(req(headers = cookie)) is GuardResult.Allow)
        access.revokeSession(token)
        assertEquals(401, reject(guard.check(req(headers = cookie))).status)
    }

    @Test
    fun staleCookieDoesNotCountAsAWrongCode() {
        val cookie = mapOf("cookie" to "sv_session=" + "0".repeat(64))
        repeat(20) { assertEquals(401, reject(guard.check(req(headers = cookie))).status) }
        assertEquals(0, limiter.retryAfterSeconds("192.168.1.10"))
    }

    @Test
    fun fiveWrongCodesLockTheAddressEvenForTheRightCode() {
        val wrong = mapOf("x-access-code" to "nope")
        repeat(5) { assertEquals(401, reject(guard.check(req(headers = wrong))).status) }
        val locked = reject(guard.check(req(headers = withCode())))
        assertEquals(429, locked.status)
        assertEquals(60, locked.retryAfterSeconds)
        assertEquals(429, reject(guard.check(req(headers = wrong))).status)
        now += 61_000L
        assertTrue(guard.check(req(headers = withCode())) is GuardResult.Allow)
    }

    @Test
    fun forwardingHeadersDoNotChangeWhoIsLocked() {
        for (i in 1..5) {
            val headers = mapOf("x-access-code" to "nope", "x-forwarded-for" to "10.9.9.$i", "x-real-ip" to "10.8.8.$i")
            assertEquals(401, reject(guard.check(req(headers = headers))).status)
        }
        val spoof = withCode() + mapOf("x-forwarded-for" to "10.1.1.1")
        assertEquals(429, reject(guard.check(req(headers = spoof))).status)
    }

    @Test
    fun forwardingHeadersGrantNothing() {
        val headers = mapOf("x-forwarded-for" to "127.0.0.1", "x-real-ip" to "127.0.0.1", "forwarded" to "for=127.0.0.1")
        assertEquals(401, reject(guard.check(req(headers = headers))).status)
    }

    @Test
    fun loginGivesASessionForTheRightCodeAndLocksAfterFiveWrongOnes() {
        val peer = "192.168.1.20"
        repeat(5) { assertTrue(login.login(peer, "nope") is LoginResult.Invalid) }
        val locked = login.login(peer, access.currentCode())
        assertTrue(locked is LoginResult.Locked)
        assertEquals(60, (locked as LoginResult.Locked).retryAfterSeconds)

        val other = login.login("192.168.1.21", access.currentCode())
        assertTrue(other is LoginResult.Success)
        assertTrue(access.isValidSession((other as LoginResult.Success).token))
    }

    @Test
    fun cookieParsing() {
        assertEquals("abc", parseCookie("a=1; sv_session=abc; b=2", "sv_session"))
        assertNull(parseCookie("a=1; b=2", "sv_session"))
        assertNull(parseCookie(null, "sv_session"))
        assertNull(parseCookie("xsv_session=abc", "sv_session"))
    }
}
