package com.tpn.streamviewer.server

import android.util.Log
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale

/** In-memory ring of log lines served by GET /api/logs. Moved from AndroidWebServer.addLog. */
internal class LogBuffer(private val tag: String, private val maxLogs: Int = 2000) {
    private val logs = ArrayDeque<String>()

    fun add(message: String) {
        val timestamp = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date())
        val oneLine = message.replace('\n', ' ').replace('\r', ' ')
        val logEntry = "[$timestamp] $oneLine"
        synchronized(logs) {
            logs.add(logEntry)
            if (logs.size > maxLogs) {
                logs.removeFirst()
            }
        }
        Log.d(tag, oneLine)
    }

    fun text(): String {
        return synchronized(logs) {
            logs.joinToString("\n")
        }
    }
}
