package com.tpn.streamviewer.esphome

import com.tpn.streamviewer.security.SecretStore

/**
 * The ESPHome switch. Off by default: nothing listens on [PORT] and nothing is advertised until
 * it is turned on. It is kept in the same private preferences as the access code (and, later, the
 * ESPHome key), so one file holds everything this feature saves.
 */
class EsphomeSettings(private val store: SecretStore) {
    var enabled: Boolean
        get() = synchronized(store) { store.getString(KEY_ENABLED) == ON }
        set(value) = synchronized(store) { store.putString(KEY_ENABLED, if (value) ON else OFF) }

    companion object {
        const val KEY_ENABLED = "esphome_enabled"

        /** The port the ESPHome native API uses by default. */
        const val PORT = 6053

        private const val ON = "true"
        private const val OFF = "false"
    }
}
