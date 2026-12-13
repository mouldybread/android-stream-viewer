package com.tpn.streamviewer.security

import java.net.URI
import java.net.URISyntaxException
import java.util.Locale

sealed class SourceCheck {
    class Ok(val source: String) : SourceCheck()
    class Rejected(val reason: String) : SourceCheck()
}

/**
 * Rules for a new go2rtc stream made from the web page. The source goes to go2rtc, which opens it,
 * so only network schemes are allowed: go2rtc also accepts sources such as exec: that run a
 * command on its host. The source can carry camera credentials: callers must not store, log or
 * return it.
 */
object StreamSource {
    private val SCHEMES = setOf("rtsp", "rtsps", "rtmp", "http", "https")
    private val NEW_NAME = Regex("^[A-Za-z0-9_.-]{1,64}$")
    private const val MAX_LENGTH = 2048

    /** Letters, digits, underscore, hyphen and dot: a name that is safe in a go2rtc query and URL. */
    fun isValidNewStreamName(name: String): Boolean = NEW_NAME.matches(name)

    fun check(raw: String?): SourceCheck {
        val text = raw?.trim() ?: ""
        if (text.isEmpty()) return SourceCheck.Rejected("Missing source URL")
        if (text.length > MAX_LENGTH) return SourceCheck.Rejected("Source URL too long")
        if (text.any { it.isISOControl() || it.isWhitespace() }) {
            return SourceCheck.Rejected("Source URL must not contain spaces or control characters")
        }
        val uri = try {
            URI(text)
        } catch (e: URISyntaxException) {
            return SourceCheck.Rejected("Invalid source URL")
        }
        val scheme = uri.scheme?.lowercase(Locale.ROOT)
        if (scheme == null || scheme !in SCHEMES) {
            return SourceCheck.Rejected("Source must start with rtsp://, rtsps://, rtmp://, http:// or https://")
        }
        if (uri.host.isNullOrEmpty()) return SourceCheck.Rejected("Source URL has no host")
        return SourceCheck.Ok(text)
    }
}
