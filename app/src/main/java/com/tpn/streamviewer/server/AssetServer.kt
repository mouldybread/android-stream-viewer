package com.tpn.streamviewer.server

import android.content.Context
import android.util.Log
import fi.iki.elonen.NanoHTTPD.MIME_PLAINTEXT
import fi.iki.elonen.NanoHTTPD.Response
import fi.iki.elonen.NanoHTTPD.newChunkedResponse
import fi.iki.elonen.NanoHTTPD.newFixedLengthResponse
import java.io.File

/** Serves files from the app's assets. Moved from AndroidWebServer.serveFile. */
internal class AssetServer(
    private val context: Context,
    private val log: LogBuffer
) {
    private val tag = "AndroidWebServer"

    private fun addLog(message: String) = log.add(message)

    fun serveFile(rawFilename: String): Response {
        return try {
            val normalizedPath = File("/$rawFilename").normalize().path.trimStart('/')

            if (normalizedPath.contains("..") || normalizedPath.startsWith("/")) {
                return newFixedLengthResponse(Response.Status.FORBIDDEN, MIME_PLAINTEXT, "Forbidden")
            }

            val targetFile = if (normalizedPath.isEmpty()) "index.html" else normalizedPath
            val inputStream = context.assets.open(targetFile)
            val mimeType = when {
                targetFile.endsWith(".html") -> "text/html"
                targetFile.endsWith(".css") -> "text/css"
                targetFile.endsWith(".js") -> "application/javascript"
                targetFile.endsWith(".json") -> "application/json"
                targetFile.endsWith(".png") -> "image/png"
                targetFile.endsWith(".jpg") || targetFile.endsWith(".jpeg") -> "image/jpeg"
                else -> "application/octet-stream"
            }
            newChunkedResponse(Response.Status.OK, mimeType, inputStream)
        } catch (e: Exception) {
            Log.e(tag, "Error serving file: $rawFilename", e)
            addLog("File serve error: $rawFilename - ${e.message}")
            newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "File not found: $rawFilename")
        }
    }
}
