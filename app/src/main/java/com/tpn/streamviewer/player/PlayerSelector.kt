package com.tpn.streamviewer.player

/**
 * Chooses the player for a camera and remembers which players keep failing.
 *
 * The order of preference is [PlayerKind.MEDIA3] then [PlayerKind.WEBVIEW]. A camera starts with
 * its own override, or else [globalDefault]. After [maxFailures] failed starts in a row a player
 * is skipped for that camera for [rememberMs], and the next one in the order is used. The last
 * player in the order is never skipped, so a camera always has a player. After [rememberMs] the
 * skipped player is tried again.
 */
class PlayerSelector(
    private val now: () -> Long = { System.currentTimeMillis() },
    private val rememberMs: Long = DEFAULT_REMEMBER_MS,
    private val maxFailures: Int = DEFAULT_MAX_FAILURES
) {
    private class Entry(var failures: Int = 0, var blockedUntil: Long = 0L)

    private val lock = Any()
    private val entries = HashMap<Pair<String, PlayerKind>, Entry>()

    @Volatile
    var globalDefault: PlayerKind = PlayerKind.DEFAULT

    /** The player to start for [cameraKey]. [cameraOverride] is the camera's own setting, if any. */
    fun choose(cameraKey: String, cameraOverride: PlayerKind? = null): PlayerKind = synchronized(lock) {
        val preferred = cameraOverride ?: globalDefault
        val start = ORDER.indexOf(preferred)
        for (i in start until ORDER.size) {
            val kind = ORDER[i]
            if (!isBlocked(cameraKey, kind)) return kind
        }
        ORDER.last()
    }

    /** A start of [kind] failed. Returns the player to use next for this camera. */
    fun reportFailure(cameraKey: String, kind: PlayerKind, cameraOverride: PlayerKind? = null): PlayerKind =
        synchronized(lock) {
            if (kind != ORDER.last()) {
                val entry = entries.getOrPut(cameraKey to kind) { Entry() }
                entry.failures++
                if (entry.failures >= maxFailures) {
                    entry.blockedUntil = now() + rememberMs
                    entry.failures = 0
                }
            }
            choose(cameraKey, cameraOverride)
        }

    /** [kind] showed a picture: forget its failures for this camera. */
    fun reportSuccess(cameraKey: String, kind: PlayerKind) {
        synchronized(lock) { entries.remove(cameraKey to kind) }
    }

    private fun isBlocked(cameraKey: String, kind: PlayerKind): Boolean {
        val entry = entries[cameraKey to kind] ?: return false
        return entry.blockedUntil > now()
    }

    companion object {
        val ORDER: List<PlayerKind> = listOf(PlayerKind.MEDIA3, PlayerKind.WEBVIEW)
        const val DEFAULT_REMEMBER_MS = 30L * 60L * 1000L
        const val DEFAULT_MAX_FAILURES = 3
    }
}
