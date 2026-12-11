package com.tpn.streamviewer.player

import android.content.SharedPreferences
import androidx.core.content.edit

/**
 * The saved player settings, read by the server and by the screen. They share one preferences
 * file, so the lock is the preferences object itself, like the other settings.
 */
class PlayerSettings(private val prefs: SharedPreferences) {
    /** The player used when a camera has no setting of its own. */
    val player: PlayerKind
        get() = synchronized(prefs) { PlayerKind.parse(prefs.getString(KEY_PLAYER, null)) } ?: PlayerKind.DEFAULT

    /** Low-power mode: a small sub-stream, no audio, one stream at a time. Off by default. */
    val lowPower: Boolean
        get() = synchronized(prefs) { prefs.getBoolean(KEY_LOW_POWER, false) }

    /** Saves the given values in one write; a null value is left as it is. */
    fun update(player: PlayerKind?, lowPower: Boolean?) {
        synchronized(prefs) {
            prefs.edit {
                if (player != null) putString(KEY_PLAYER, player.id)
                if (lowPower != null) putBoolean(KEY_LOW_POWER, lowPower)
            }
        }
    }

    companion object {
        const val KEY_PLAYER = "player"
        const val KEY_LOW_POWER = "low_power"
    }
}
