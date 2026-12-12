package com.tpn.streamviewer.launch

import android.content.Intent
import android.util.Log
import com.tpn.streamviewer.BuildConfig

/**
 * Launch extras that exist for tests only, so an emulator test can see a whole burn-in blank in
 * seconds instead of waiting two hours.
 *
 *     adb shell am start -n com.tpn.streamviewer/.MainActivity \
 *         --ei debug_burn_in_interval_s 15 --ei debug_burn_in_duration_s 5
 *
 * They are read only when [BuildConfig.DEBUG] is true, so a release build ignores them, and they
 * come only from a launch intent: there is no web route for them. The values are limited so a
 * wrong value cannot turn the protection off or leave the screen blank.
 */
object DebugExtras {
    const val EXTRA_BURN_IN_INTERVAL_S = "debug_burn_in_interval_s"
    const val EXTRA_BURN_IN_DURATION_S = "debug_burn_in_duration_s"

    const val MIN_INTERVAL_S = 5L
    const val MAX_INTERVAL_S = 3600L
    const val MIN_DURATION_S = 1L
    const val MAX_DURATION_S = 600L

    data class BurnInTimings(val intervalSeconds: Long, val durationSeconds: Long)

    /**
     * Both values are needed. Each is a whole number of seconds inside its limits, and the blank
     * must be shorter than the interval. Anything else gives null, which means "no override".
     */
    fun parseBurnInTimings(interval: Any?, duration: Any?): BurnInTimings? {
        val intervalSeconds = IntentExtras.asText(interval)?.toLongOrNull() ?: return null
        val durationSeconds = IntentExtras.asText(duration)?.toLongOrNull() ?: return null
        if (intervalSeconds !in MIN_INTERVAL_S..MAX_INTERVAL_S) return null
        if (durationSeconds !in MIN_DURATION_S..MAX_DURATION_S) return null
        if (durationSeconds >= intervalSeconds) return null
        return BurnInTimings(intervalSeconds, durationSeconds)
    }

    /** The burn-in timings the launch intent asks for, or null. Always null in a release build. */
    @Suppress("DEPRECATION")
    fun burnInTimings(intent: Intent?): BurnInTimings? {
        if (!BuildConfig.DEBUG || intent == null) return null
        return try {
            val extras = intent.extras ?: return null
            parseBurnInTimings(extras.get(EXTRA_BURN_IN_INTERVAL_S), extras.get(EXTRA_BURN_IN_DURATION_S))
        } catch (e: Exception) {
            Log.w("StreamViewer", "Could not read the debug launch extras", e)
            null
        }
    }
}
