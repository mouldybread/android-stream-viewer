package com.tpn.streamviewer.server

import fi.iki.elonen.NanoHTTPD.IHTTPSession

/** The largest request body a handler will read. The guard refuses larger ones first. */
internal const val MAX_BODY_BYTES = 65_536

/**
 * Reads the request body as UTF-8 text. It reads exactly Content-Length bytes, never more than
 * [MAX_BODY_BYTES], and returns null when there is no body.
 */
internal fun extractPostData(session: IHTTPSession): String? {
    val length = session.headers["content-length"]?.trim()?.toIntOrNull() ?: return null
    if (length <= 0) return null
    if (length > MAX_BODY_BYTES) {
        throw IllegalArgumentException("Request body too large")
    }
    val buffer = ByteArray(length)
    val input = session.inputStream
    var read = 0
    while (read < length) {
        val n = input.read(buffer, read, length - read)
        if (n < 0) break
        read += n
    }
    return String(buffer, 0, read, Charsets.UTF_8)
}
