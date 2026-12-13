package com.tpn.streamviewer.server

import android.content.SharedPreferences
import androidx.core.content.edit
import com.tpn.streamviewer.esphome.entities.HomeEntities

/**
 * The tour interval saved on the device, in seconds per camera. The page, the HTTP API and the
 * ESPHome Tour interval entity read and write this one value. The preference key is the one the
 * entity has always used, so a value saved earlier survives the update.
 */
internal object TourInterval {
    fun read(prefs: SharedPreferences): Int = synchronized(prefs) {
        prefs.getInt(HomeControls.KEY_TOUR_INTERVAL, HomeEntities.DEFAULT_TOUR_INTERVAL)
    }.coerceIn(HomeEntities.MIN_TOUR_INTERVAL, HomeEntities.MAX_TOUR_INTERVAL)

    /** Saves [seconds], limited to the range of the entity, and returns what was saved. */
    fun write(prefs: SharedPreferences, seconds: Int): Int {
        val value = seconds.coerceIn(HomeEntities.MIN_TOUR_INTERVAL, HomeEntities.MAX_TOUR_INTERVAL)
        synchronized(prefs) {
            prefs.edit { putInt(HomeControls.KEY_TOUR_INTERVAL, value) }
        }
        return value
    }
}