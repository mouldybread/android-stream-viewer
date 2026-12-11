package com.tpn.streamviewer.security

/** Returns the value of one cookie from a `Cookie` request header, or null. */
fun parseCookie(header: String?, name: String): String? {
    if (header.isNullOrEmpty()) return null
    for (part in header.split(";")) {
        val trimmed = part.trim()
        val eq = trimmed.indexOf('=')
        if (eq <= 0) continue
        if (trimmed.substring(0, eq) == name) {
            return trimmed.substring(eq + 1)
        }
    }
    return null
}
