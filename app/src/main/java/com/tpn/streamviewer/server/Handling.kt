package com.tpn.streamviewer.server

import android.util.Log
import fi.iki.elonen.NanoHTTPD.Response

/**
 * Runs a handler body. An [ApiError] becomes its own status; anything else is logged and becomes
 * a 500 with a generic message, so no exception text reaches the client.
 */
internal fun guarded(log: LogBuffer, tag: String, what: String, block: () -> Response): Response =
    try {
        block()
    } catch (e: ApiError) {
        Responses.error(e.status, e.message ?: "Request failed")
    } catch (e: Exception) {
        Log.e(tag, "$what failed", e)
        log.add("$what failed: ${e.message}")
        Responses.error(Response.Status.INTERNAL_ERROR, "Internal error")
    }
