package com.tpn.streamviewer.security

import java.net.URI
import java.net.URISyntaxException
import java.util.Locale

/** What the guard needs to know about a request. Header names must be lower case. */
class RequestInfo(
    val method: String,
    val path: String,
    val headers: Map<String, String>,
    val peerAddress: String
)

sealed class GuardResult {
    object Allow : GuardResult()
    class Reject(
        val status: Int,
        val message: String,
        val retryAfterSeconds: Int = 0,
        val redirectTo: String? = null
    ) : GuardResult()
}

/**
 * One pipeline that runs before any request body is read: Host, method, body size, Origin,
 * then authentication. It never looks at forwarding headers.
 *
 * A valid session cookie is accepted before the rate limiter is consulted: a token has 256 bits,
 * so there is nothing to guess, and a lockout caused by someone else's wrong codes must not
 * shut a signed-in browser out. Access codes sent in a header stay rate limited.
 */
class RequestGuard(
    private val access: AccessControl,
    private val limiter: RateLimiter,
    private val serverPort: Int,
    private val deviceAddresses: () -> Set<String>,
    private val maxBodyBytes: Long = MAX_BODY_BYTES
) {
    fun check(req: RequestInfo): GuardResult {
        val host = req.headers["host"]
        if (host == null || !isAllowedHost(host)) {
            return GuardResult.Reject(403, "Forbidden host")
        }

        val method = req.method.uppercase(Locale.ROOT)
        if (method != "GET" && method != "HEAD" && method != "POST") {
            return GuardResult.Reject(405, "Method not allowed")
        }

        if (method == "POST") {
            if (req.headers.containsKey("transfer-encoding")) {
                return GuardResult.Reject(411, "Content-Length required")
            }
            val lengthHeader = req.headers["content-length"]
            if (lengthHeader != null) {
                val length = lengthHeader.trim().toLongOrNull()
                if (length == null || length < 0) {
                    return GuardResult.Reject(400, "Invalid Content-Length")
                }
                if (length > maxBodyBytes) {
                    return GuardResult.Reject(413, "Request body too large")
                }
            }
            val source = req.headers["origin"] ?: req.headers["referer"]
            if (source != null && !sameAuthority(source, host)) {
                return GuardResult.Reject(403, "Cross-origin request refused")
            }
        }

        if (isOpen(method, req.path)) {
            return GuardResult.Allow
        }

        val session = parseCookie(req.headers["cookie"], SESSION_COOKIE)
        if (session != null && access.isValidSession(session)) {
            return GuardResult.Allow
        }

        val wait = limiter.retryAfterSeconds(req.peerAddress)
        if (wait > 0) {
            return GuardResult.Reject(429, "Too many attempts", retryAfterSeconds = wait)
        }

        val code = req.headers["x-access-code"]
        if (code != null) {
            if (access.checkCode(code)) {
                limiter.recordSuccess(req.peerAddress)
                return GuardResult.Allow
            }
            limiter.recordFailure(req.peerAddress)
            return GuardResult.Reject(401, "Invalid access code")
        }

        if (method == "GET" && (req.path == "/" || req.path == "/index.html")) {
            return GuardResult.Reject(302, "Login required", redirectTo = LOGIN_PAGE)
        }
        return GuardResult.Reject(401, "Access code required")
    }

    /** Host must be a device address or loopback, with the server port. */
    fun isAllowedHost(host: String): Boolean {
        val value = host.trim().lowercase(Locale.ROOT)
        val colon = value.lastIndexOf(':')
        if (colon <= 0) return false
        val name = value.substring(0, colon)
        val port = value.substring(colon + 1).toIntOrNull() ?: return false
        if (port != serverPort) return false
        return name == "127.0.0.1" || name == "localhost" || deviceAddresses().contains(name)
    }

    private fun isOpen(method: String, path: String): Boolean {
        if ((method == "GET" || method == "HEAD") && OPEN_GET_PATHS.contains(path)) {
            return true
        }
        return method == "POST" && path == LOGIN_PATH
    }

    private fun sameAuthority(source: String, host: String): Boolean {
        if (source.trim().equals("null", ignoreCase = true)) return false
        return try {
            val authority = URI(source.trim()).authority ?: return false
            authority.lowercase(Locale.ROOT) == host.trim().lowercase(Locale.ROOT)
        } catch (e: URISyntaxException) {
            false
        }
    }

    companion object {
        const val SESSION_COOKIE = "sv_session"
        const val LOGIN_PAGE = "/login.html"
        const val LOGIN_PATH = "/api/login"
        const val MAX_BODY_BYTES = 65_536L

        // The sign-in page and what it loads need no session. theme.js is one of them so the
        // sign-in page follows the saved theme too.
        private val OPEN_GET_PATHS = setOf(
            "/api/health",
            "/login.html",
            "/login.js",
            "/style.css",
            "/theme.js"
        )
    }
}
