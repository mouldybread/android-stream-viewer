package com.tpn.streamviewer.esphome

import com.tpn.streamviewer.security.SecretStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EsphomeSettingsTest {
    private class MemoryStore : SecretStore {
        val values = mutableMapOf<String, String>()
        override fun getString(key: String): String? = values[key]
        override fun putString(key: String, value: String) {
            values[key] = value
        }
        override fun remove(key: String) {
            values.remove(key)
        }
    }

    @Test
    fun `the switch is off until it is turned on`() {
        assertFalse(EsphomeSettings(MemoryStore()).enabled)
    }

    @Test
    fun `the switch is saved in both directions`() {
        val store = MemoryStore()
        EsphomeSettings(store).enabled = true
        assertTrue(EsphomeSettings(store).enabled)
        EsphomeSettings(store).enabled = false
        assertFalse(EsphomeSettings(store).enabled)
    }

    @Test
    fun `any other stored value counts as off`() {
        val store = MemoryStore()
        for (junk in listOf("", "TRUE", "1", "yes", "on", " true")) {
            store.putString(EsphomeSettings.KEY_ENABLED, junk)
            assertFalse("'$junk' must not turn the feature on", EsphomeSettings(store).enabled)
        }
    }

    @Test
    fun `the port is the one ESPHome uses`() {
        assertEquals(6053, EsphomeSettings.PORT)
    }
}
