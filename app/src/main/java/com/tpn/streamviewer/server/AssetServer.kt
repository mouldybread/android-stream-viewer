package com.tpn.streamviewer.server

import android.content.Context
import android.util.Log
import fi.iki.elonen.NanoHTTPD.MIME_PLAINTEXT
import fi.iki.elonen.NanoHTTPD.Response
import fi.iki.elonen.NanoHTTPD.newChunkedResponse
import fi.iki.elonen.NanoHTTPD.newFixedLengthResponse
import java.io.IOException

/**
 * Serves the web UI from assets/web/ only. A name must be a plain file name with a known
 * extension: no folders, no dot segments. Anything else is a 404 that does not echo the request.
 */
internal class AssetServer(
    private val context: Context,
    private val log: LogBuffer
) {
    private val tag = "AndroidWebServer"
    private val allowedName = Regex("^[A-Za-z0-9_-]+\\.(html|css|js|png|jpg|jpeg|ico)$")

    fun serveFile(rawFilename: String): Response {
        val name = if (rawFilename.isEmpty()) "index.html" else rawFilename
        if (!allowedName.matches(name)) {
            return notFound()
        }
        return try {
            val inputStream = context.assets.open("web/$name")
            newChunkedResponse(Response.Status.OK, mimeTypeFor(name), inputStream)
        } catch (e: IOException) {
            Log.e(tag, "Error serving file", e)
            log.add("File serve error: ${e.javaClass.simpleName}")
            notFound()
        }
    }

    private fun notFound(): Response =
        newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "Not found")

    private fun mimeTypeFor(name: String): String = when {
        name.endsWith(".html") -> "text/html; charset=utf-8"
        name.endsWith(".css") -> "text/css; charset=utf-8"
        name.endsWith(".js") -> "application/javascript; charset=utf-8"
        name.endsWith(".png") -> "image/png"
        name.endsWith(".jpg") || name.endsWith(".jpeg") -> "image/jpeg"
        name.endsWith(".ico") -> "image/x-icon"
        else -> "application/octet-stream"
    }
}
