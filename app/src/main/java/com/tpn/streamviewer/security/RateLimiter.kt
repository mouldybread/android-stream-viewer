package com.tpn.streamviewer.security

/**
 * Locks out an address after repeated wrong codes: 5 wrong codes lock it for 60 s, each further
 * lock doubles up to 3600 s. A global limit of 20 wrong codes in 10 minutes blocks every address
 * until the oldest of them ages out. The key is the socket peer address only.
 */
class RateLimiter(private val clock: () -> Long = { System.currentTimeMillis() }) {
    private class Entry {
        var failures = 0
        var lockedUntil = 0L
        var lockSeconds = 0
    }

    private val lock = Any()
    private val entries = LinkedHashMap<String, Entry>()
    private val globalFailures = ArrayDeque<Long>()

    /** Seconds the caller must wait, or 0 when the address may try. */
    fun retryAfterSeconds(address: String): Int = synchronized(lock) {
        val now = clock()
        pruneGlobal(now)
        var waitMs = 0L
        val entry = entries[address]
        if (entry != null && entry.lockedUntil > now) {
            waitMs = entry.lockedUntil - now
        }
        if (globalFailures.size >= GLOBAL_LIMIT) {
            val globalWait = globalFailures.first() + GLOBAL_WINDOW_MS - now
            if (globalWait > waitMs) {
                waitMs = globalWait
            }
        }
        if (waitMs <= 0L) 0 else ((waitMs + 999L) / 1000L).toInt()
    }

    fun recordFailure(address: String) {
        synchronized(lock) {
            val now = clock()
            pruneGlobal(now)
            globalFailures.addLast(now)
            while (globalFailures.size > GLOBAL_LIMIT * 2) {
                globalFailures.removeFirst()
            }
            val entry = entries.getOrPut(address) { Entry() }
            entry.failures++
            if (entry.failures >= PER_ADDRESS_LIMIT) {
                entry.failures = 0
                entry.lockSeconds = if (entry.lockSeconds == 0) {
                    BASE_LOCK_SECONDS
                } else {
                    minOf(entry.lockSeconds * 2, MAX_LOCK_SECONDS)
                }
                entry.lockedUntil = now + entry.lockSeconds * 1000L
            }
            trim(now)
        }
    }

    fun recordSuccess(address: String) {
        synchronized(lock) {
            entries.remove(address)
        }
    }

    private fun pruneGlobal(now: Long) {
        while (globalFailures.isNotEmpty() && now - globalFailures.first() >= GLOBAL_WINDOW_MS) {
            globalFailures.removeFirst()
        }
    }

    private fun trim(now: Long) {
        if (entries.size <= MAX_ENTRIES) return
        val iterator = entries.entries.iterator()
        while (iterator.hasNext() && entries.size > MAX_ENTRIES) {
            val candidate = iterator.next().value
            if (candidate.lockedUntil < now - ENTRY_MAX_AGE_MS) {
                iterator.remove()
            }
        }
        while (entries.size > MAX_ENTRIES) {
            val first = entries.keys.iterator().next()
            entries.remove(first)
        }
    }

    companion object {
        const val PER_ADDRESS_LIMIT = 5
        const val BASE_LOCK_SECONDS = 60
        const val MAX_LOCK_SECONDS = 3600
        const val GLOBAL_LIMIT = 20
        const val GLOBAL_WINDOW_MS = 10 * 60 * 1000L
        private const val MAX_ENTRIES = 1000
        private const val ENTRY_MAX_AGE_MS = 60 * 60 * 1000L
    }
}
