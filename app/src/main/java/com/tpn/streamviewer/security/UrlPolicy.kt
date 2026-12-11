package com.tpn.streamviewer.security

import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI
import java.net.URISyntaxException
import java.util.Locale

sealed class UrlCheck {
    class Ok(val url: String) : UrlCheck()
    class Rejected(val reason: String) : UrlCheck()
}

/**
 * Which go2rtc URLs the server may be pointed at: http or https, and a host that is a private
 * (RFC 1918), link-local, loopback or shared (100.64.0.0/10) address, or the host already saved.
 * Every address a name resolves to must pass. A name is resolved again when the app connects, so
 * a name that changes its answer between the two lookups is not covered.
 */
class UrlPolicy(
    private val savedUrl: () -> String?,
    private val resolver: (String) -> List<InetAddress> = { host -> InetAddress.getAllByName(host).toList() }
) {
    fun check(raw: String?): UrlCheck {
        val normalized = normalize(raw) ?: return UrlCheck.Rejected("Missing URL")
        if (normalized.length > MAX_URL_LENGTH) {
            return UrlCheck.Rejected("URL too long")
        }
        val uri = parse(normalized) ?: return UrlCheck.Rejected("Invalid URL")
        val scheme = uri.scheme?.lowercase(Locale.ROOT)
        if (scheme != "http" && scheme != "https") {
            return UrlCheck.Rejected("Only http and https URLs are allowed")
        }
        val host = uri.host ?: return UrlCheck.Rejected("URL has no host")
        if (uri.rawQuery != null || uri.rawFragment != null) {
            return UrlCheck.Rejected("URL must not have a query or a fragment")
        }
        if (isSavedHost(host)) {
            return UrlCheck.Ok(normalized)
        }
        val addresses = try {
            addressesOf(host)
        } catch (e: Exception) {
            return UrlCheck.Rejected("Host cannot be resolved")
        }
        if (addresses.isEmpty() || !addresses.all { isAllowedAddress(it) }) {
            return UrlCheck.Rejected("Host must be a private network address")
        }
        return UrlCheck.Ok(normalized)
    }

    /** True when [raw] is the saved server, ignoring a trailing slash and a missing scheme. */
    fun isSavedServer(raw: String?): Boolean {
        val saved = normalize(savedUrl()) ?: return false
        val candidate = normalize(raw) ?: return false
        return saved.equals(candidate, ignoreCase = true)
    }

    private fun normalize(raw: String?): String? {
        if (raw == null) return null
        val trimmed = raw.trim().trimEnd('/')
        if (trimmed.isEmpty()) return null
        return if (trimmed.contains("://")) trimmed else "http://$trimmed"
    }

    private fun parse(text: String): URI? {
        return try {
            URI(text)
        } catch (e: URISyntaxException) {
            null
        }
    }

    private fun isSavedHost(host: String): Boolean {
        val saved = normalize(savedUrl()) ?: return false
        val savedHost = parse(saved)?.host ?: return false
        return savedHost.equals(host, ignoreCase = true)
    }

    private fun addressesOf(host: String): List<InetAddress> {
        if (IPV4.matches(host)) {
            val parts = host.split(".")
            val bytes = ByteArray(4)
            for (i in 0 until 4) {
                val part = parts[i]
                if (part.length > 1 && part.startsWith("0")) {
                    throw IllegalArgumentException("Leading zero in address")
                }
                val value = part.toInt()
                if (value > 255) {
                    throw IllegalArgumentException("Octet out of range")
                }
                bytes[i] = value.toByte()
            }
            return listOf(InetAddress.getByAddress(bytes))
        }
        if (host.startsWith("[") && host.endsWith("]")) {
            return listOf(InetAddress.getByName(host.substring(1, host.length - 1)))
        }
        return resolver(host)
    }

    private fun isAllowedAddress(address: InetAddress): Boolean {
        if (address.isAnyLocalAddress || address.isMulticastAddress) return false
        if (address.isLoopbackAddress || address.isLinkLocalAddress || address.isSiteLocalAddress) {
            return true
        }
        val bytes = address.address
        if (address is Inet6Address) {
            return (bytes[0].toInt() and 0xFE) == 0xFC
        }
        if (bytes.size == 4) {
            val first = bytes[0].toInt() and 0xff
            val second = bytes[1].toInt() and 0xff
            return first == 100 && second in 64..127
        }
        return false
    }

    companion object {
        private const val MAX_URL_LENGTH = 2048
        private val IPV4 = Regex("^[0-9]{1,3}(\\.[0-9]{1,3}){3}$")
    }
}
