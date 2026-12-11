package com.tpn.streamviewer.server

import com.tpn.streamviewer.security.GuardResult
import fi.iki.elonen.NanoHTTPD.Response
import fi.iki.elonen.NanoHTTPD.newFixedLengthResponse
import org.json.JSONObject

/** A status line for codes the NanoHTTPD enum may not have. */
internal class CodeStatus(private val code: Int, private val text: String) : Response.IStatus {
    override fun getRequestStatus(): Int = code

    override fun getDescription(): String = "$code $text"
}

/** Response helpers and the headers every response carries. */
internal object Responses {
    private const val CSP = "default-src 'self'; script-src 'self'; style-src 'self'; " +
        "img-src 'self' data:; connect-src 'self'; frame-ancestors 'none'; " +
        "base-uri 'none'; form-action 'self'"

    fun statusFor(code: Int): Response.IStatus {
        val text = when (code) {
            302 -> "Found"
            400 -> "Bad Request"
            401 -> "Unauthorized"
            403 -> "Forbidden"
            405 -> "Method Not Allowed"
            411 -> "Length Required"
            413 -> "Payload Too Large"
            429 -> "Too Many Requests"
            else -> "Error"
        }
        return CodeStatus(code, text)
    }

    fun json(status: Response.IStatus, body: JSONObject): Response =
        newFixedLengthResponse(status, "application/json", body.toString())

    fun error(status: Response.IStatus, message: String): Response =
        json(status, JSONObject().put("error", message))

    fun reject(result: GuardResult.Reject): Response {
        val redirect = result.redirectTo
        val response = if (redirect != null) {
            val found = newFixedLengthResponse(statusFor(302), "text/plain", "Login required")
            found.addHeader("Location", redirect)
            found
        } else {
            error(statusFor(result.status), result.message)
        }
        if (result.retryAfterSeconds > 0) {
            response.addHeader("Retry-After", result.retryAfterSeconds.toString())
        }
        return response
    }

    fun secure(response: Response, path: String): Response {
        response.addHeader("X-Content-Type-Options", "nosniff")
        response.addHeader("X-Frame-Options", "DENY")
        response.addHeader("Referrer-Policy", "no-referrer")
        response.addHeader("Cross-Origin-Resource-Policy", "same-origin")
        response.addHeader("Content-Security-Policy", CSP)
        response.addHeader("Cache-Control", if (path.startsWith("/api/")) "no-store" else "no-cache")
        return response
    }
}
