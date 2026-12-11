package com.tpn.streamviewer.supervisor

/**
 * The retry delays used everywhere in the app: 5, 10, 20, 40 and 80 seconds, then 80 seconds
 * again. [reset] starts over after a success.
 */
class Backoff(private val stepsMs: List<Long> = DEFAULT_STEPS_MS) {
    private var level = 0

    /** How many delays have been handed out since the last [reset]. */
    val attempts: Int get() = level

    fun nextDelayMs(): Long {
        val delay = stepsMs[minOf(level, stepsMs.size - 1)]
        if (level < stepsMs.size) level++
        return delay
    }

    fun reset() {
        level = 0
    }

    companion object {
        val DEFAULT_STEPS_MS: List<Long> = listOf(5_000L, 10_000L, 20_000L, 40_000L, 80_000L)
    }
}
