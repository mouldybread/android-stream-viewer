package com.tpn.streamviewer.security

import java.net.URI
import java.net.URISyntaxException

/** Keeps credentials and control characters out of log lines and status responses. */
object Redact {
    private const val MAX_PATH = 120

    /** scheme://host[:port][path] only: no user info, query or fragment. */
    fun url(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        val text = raw.trim()
        return try {
            val uri = URI(if (text.contains("://")) text else "http://$text")
            val host = uri.host ?: return "<url>"
            val out = StringBuilder()
            out.append(uri.scheme ?: "http").append("://").append(host)
            if (uri.port != -1) {
                out.append(':').append(uri.port)
            }
            val path = uri.rawPath
            if (!path.isNullOrEmpty()) {
                out.append(path)
            }
            out.toString()
        } catch (e: URISyntaxException) {
            "<invalid url>"
        }
    }

    /** A request path that is safe to write to a log line. */
    fun path(raw: String): String {
        val out = StringBuilder()
        for (ch in raw.take(MAX_PATH)) {
            out.append(if (ch < ' ' || ch == '\u007f') '?' else ch)
        }
        return out.toString()
    }
}
