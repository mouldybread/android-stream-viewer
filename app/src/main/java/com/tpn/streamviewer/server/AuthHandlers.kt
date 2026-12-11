package com.tpn.streamviewer.server

import com.tpn.streamviewer.security.AccessControl
import com.tpn.streamviewer.security.LoginResult
import com.tpn.streamviewer.security.LoginService
import com.tpn.streamviewer.security.RequestGuard
import com.tpn.streamviewer.security.parseCookie
import fi.iki.elonen.NanoHTTPD.IHTTPSession
import fi.iki.elonen.NanoHTTPD.Response
import org.json.JSONObject

/** POST /api/login and POST /api/logout. */
internal class AuthHandlers(
    private val loginService: LoginService,
    private val access: AccessControl,
    private val log: LogBuffer
) {
    fun handleLogin(session: IHTTPSession, peer: String): Response {
        val code = try {
            val body = extractPostData(session)
            if (body.isNullOrBlank()) null else JSONObject(body).optString("code", "")
        } catch (e: Exception) {
            null
        }

        return when (val result = loginService.login(peer, code)) {
            is LoginResult.Success -> {
                log.add("Login from $peer")
                val response = Responses.json(Response.Status.OK, JSONObject().put("success", true))
                response.addHeader("Set-Cookie", sessionCookie(result.token, SESSION_MAX_AGE_SECONDS))
                response
            }
            is LoginResult.Locked -> {
                log.add("Login refused for $peer: locked for ${result.retryAfterSeconds}s")
                val body = JSONObject()
                    .put("error", "Too many attempts")
                    .put("retryAfter", result.retryAfterSeconds)
                val response = Responses.json(Responses.statusFor(429), body)
                response.addHeader("Retry-After", result.retryAfterSeconds.toString())
                response
            }
            LoginResult.Invalid -> {
                log.add("Wrong access code from $peer")
                Responses.error(Responses.statusFor(401), "Invalid access code")
            }
        }
    }

    fun handleLogout(session: IHTTPSession): Response {
        val token = parseCookie(session.headers["cookie"], RequestGuard.SESSION_COOKIE)
        access.revokeSession(token)
        log.add("Logout")
        val response = Responses.json(Response.Status.OK, JSONObject().put("success", true))
        response.addHeader("Set-Cookie", sessionCookie("", 0))
        return response
    }

    private fun sessionCookie(value: String, maxAgeSeconds: Int): String =
        "${RequestGuard.SESSION_COOKIE}=$value; Path=/; HttpOnly; SameSite=Strict; Max-Age=$maxAgeSeconds"

    companion object {
        private const val SESSION_MAX_AGE_SECONDS = 30 * 24 * 60 * 60
    }
}
