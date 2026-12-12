package com.tpn.streamviewer.launch

import android.content.Context
import android.content.Intent
import android.os.Process
import android.util.Log
import com.tpn.streamviewer.BuildConfig

/**
 * Launch extras that exist for tests only, so an emulator test can see a whole burn-in blank in
 * seconds instead of waiting two hours, and can kill the app process on an Android where the shell
 * is not allowed to.
 *
 *     adb shell am start -n com.tpn.streamviewer/.MainActivity \
 *         --ei debug_burn_in_interval_s 15 --ei debug_burn_in_duration_s 5
 *     adb shell am start -n com.tpn.streamviewer/.MainActivity --ez debug_kill_process true
 *
 * They are read only when [BuildConfig.DEBUG] is true, so a release build ignores them, and they
 * come only from a launch intent: there is no web route for them. The values are limited so a
 * wrong value cannot turn the protection off or leave the screen blank.
 */
object DebugExtras {
    const val EXTRA_BURN_IN_INTERVAL_S = "debug_burn_in_interval_s"
    const val EXTRA_BURN_IN_DURATION_S = "debug_burn_in_duration_s"
    const val EXTRA_KILL_PROCESS = "debug_kill_process"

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

    /** Only the boolean true, or the text "true", asks for the kill. Anything else does not. */
    fun parseKillRequest(value: Any?): Boolean = when (value) {
        is Boolean -> value
        is String -> value.trim().equals("true", ignoreCase = true)
        else -> false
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

    /** True when the launch intent asks the app to kill its own process. Always false in a release build. */
    @Suppress("DEPRECATION")
    fun killRequested(intent: Intent?): Boolean {
        if (!BuildConfig.DEBUG || intent == null) return false
        return try {
            parseKillRequest(intent.extras?.get(EXTRA_KILL_PROCESS))
        } catch (e: Exception) {
            Log.w("StreamViewer", "Could not read the debug launch extras", e)
            false
        }
    }

    /**
     * Kills this process with SIGKILL, the same as `kill -9` from outside. The screen and its task
     * are left alone on purpose: removing the task is what a swipe from the recent apps does, and
     * the test must see what the system does after a plain kill. The foreground service is sticky,
     * so Android starts it again without a screen. Does nothing in a release build.
     */
    @Suppress("UNUSED_PARAMETER")
    fun killOwnProcess(context: Context) {
        if (!BuildConfig.DEBUG) return
        Log.w("StreamViewer", "Debug launch extra: killing the app process")
        Process.killProcess(Process.myPid())
    }
}
