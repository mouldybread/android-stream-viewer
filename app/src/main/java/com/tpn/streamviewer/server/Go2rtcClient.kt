package com.tpn.streamviewer.server

import com.tpn.streamviewer.security.CameraInput
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Reads the stream names from a go2rtc server. Redirects are not followed, the response is
 * capped, and only the names come back: go2rtc's stream list also holds each source URL, which
 * can carry camera credentials.
 */
internal object Go2rtcClient {
    private const val MAX_RESPONSE_BYTES = 1_048_576

    class Result(val code: Int, val names: List<String>)

    fun fetchStreamNames(baseUrl: String): Result {
        val connection = URL("$baseUrl/api/streams").openConnection() as HttpURLConnection
        connection.requestMethod = "GET"
        connection.connectTimeout = 5000
        connection.readTimeout = 5000
        connection.instanceFollowRedirects = false
        try {
            val code = connection.responseCode
            if (code != 200) {
                return Result(code, emptyList())
            }
            val text = readLimited(connection.inputStream)
            return Result(code, parseNames(text))
        } finally {
            connection.disconnect()
        }
    }

    /**
     * Asks go2rtc to create the stream [name] from [source] (PUT /api/streams) and returns the
     * HTTP status. The source can carry camera credentials: it is sent to go2rtc only, and
     * nothing here keeps, logs or returns it.
     */
    fun putStream(baseUrl: String, name: String, source: String): Int {
        val query = "name=" + URLEncoder.encode(name, "UTF-8") + "&src=" + URLEncoder.encode(source, "UTF-8")
        val connection = URL("$baseUrl/api/streams?$query").openConnection() as HttpURLConnection
        connection.requestMethod = "PUT"
        connection.connectTimeout = 5000
        connection.readTimeout = 10000
        connection.instanceFollowRedirects = false
        try {
            return connection.responseCode
        } finally {
            connection.disconnect()
        }
    }

    /** The valid stream names in a go2rtc /api/streams response, sorted. */
    fun parseNames(text: String): List<String> {
        val json = JSONObject(text)
        val names = ArrayList<String>()
        val keys = json.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            if (CameraInput.isValidStreamName(key)) {
                names.add(key)
            }
        }
        names.sort()
        return names
    }

    /** Same shape as go2rtc's answer (name to object) with every object empty. */
    fun namesOnlyJson(names: List<String>): JSONObject {
        val out = JSONObject()
        for (name in names) {
            out.put(name, JSONObject())
        }
        return out
    }

    private fun readLimited(input: InputStream): String {
        input.use { stream ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            var total = 0
            while (true) {
                val n = stream.read(buffer)
                if (n < 0) break
                total += n
                if (total > MAX_RESPONSE_BYTES) {
                    throw IOException("Response too large")
                }
                out.write(buffer, 0, n)
            }
            return out.toString("UTF-8")
        }
    }
}
