package com.tpn.streamviewer.esphome.server

import java.net.BindException

/**
 * Tries a port, and when it is in use the next one, so the ESPHome API still starts when another
 * program (for example another app on the same device that talks to ESPHome) holds the preferred
 * port. It has no Android types, so it is tested on the JVM.
 */
object PortFallback {
    /** How many ports are tried in all: preferred to preferred + 19. */
    const val DEFAULT_TRIES = 20
    private const val MAX_PORT = 65_535
    private const val MAX_CAUSE_DEPTH = 8

    /**
     * Calls [attempt] with [first], then with each next port, for [tries] ports in all (or up to
     * port 65535), and returns what the first successful call returned. If every port is in use
     * it throws a BindException that names the range and has the last failure as its cause.
     * Only a port in use moves on to the next port; any other failure is thrown at once.
     */
    fun <T> firstFree(first: Int, tries: Int, attempt: (Int) -> T): T {
        require(first in 1..MAX_PORT) { "The first port is out of range: $first" }
        require(tries >= 1) { "At least one port must be tried" }
        val last = minOf(first.toLong() + tries - 1, MAX_PORT.toLong()).toInt()
        var lastBusy: Exception? = null
        for (port in first..last) {
            try {
                return attempt(port)
            } catch (e: Exception) {
                if (!isBusy(e)) throw e
                lastBusy = e
            }
        }
        throw BindException("No free port from $first to $last").apply { initCause(lastBusy) }
    }

    /** True when the failure is a port in use: a BindException, or one that caused the failure. */
    fun isBusy(error: Throwable): Boolean {
        var current: Throwable? = error
        var depth = 0
        while (current != null && depth < MAX_CAUSE_DEPTH) {
            if (current is BindException) return true
            current = current.cause
            depth++
        }
        return false
    }
}