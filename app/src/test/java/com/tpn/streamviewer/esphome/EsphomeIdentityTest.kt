package com.tpn.streamviewer.esphome

import com.tpn.streamviewer.security.SecretStore
import java.util.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EsphomeIdentityTest {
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
    fun `the name and the MAC address have the form ESPHome expects`() {
        val identity = EsphomeIdentityStore(MemoryStore(), Random(1)).identity()
        assertTrue(identity.name, Regex("stream-viewer-[0-9a-f]{4}").matches(identity.name))
        assertTrue(identity.name.length <= 31)
        assertTrue(identity.macAddress, Regex("[0-9A-F]{2}(:[0-9A-F]{2}){5}").matches(identity.macAddress))
    }

    @Test
    fun `the MAC address is locally administered and not multicast`() {
        for (seed in 1L..50L) {
            val first = EsphomeIdentityStore(MemoryStore(), Random(seed)).identity().macAddress.substring(0, 2)
            val bits = first.toInt(16)
            assertEquals("seed $seed: $first", 0x02, bits and 0x03)
        }
    }

    @Test
    fun `the identity is made once and kept`() {
        val store = MemoryStore()
        val first = EsphomeIdentityStore(store, Random(1)).identity()
        val second = EsphomeIdentityStore(store, Random(2)).identity()
        assertEquals(first, second)
        assertEquals(first.name, store.values[EsphomeIdentityStore.KEY_NAME])
        assertEquals(first.macAddress, store.values[EsphomeIdentityStore.KEY_MAC])
    }

    @Test
    fun `two installs get different identities`() {
        val a = EsphomeIdentityStore(MemoryStore(), Random(1)).identity()
        val b = EsphomeIdentityStore(MemoryStore(), Random(2)).identity()
        assertNotEquals(a.macAddress, b.macAddress)
    }

    @Test
    fun `a stored value in the wrong form is replaced`() {
        val store = MemoryStore()
        store.putString(EsphomeIdentityStore.KEY_NAME, "Living Room!")
        store.putString(EsphomeIdentityStore.KEY_MAC, "aa:bb:cc:dd:ee:ff")
        val identity = EsphomeIdentityStore(store, Random(3)).identity()
        assertTrue(Regex("stream-viewer-[0-9a-f]{4}").matches(identity.name))
        assertTrue(Regex("[0-9A-F]{2}(:[0-9A-F]{2}){5}").matches(identity.macAddress))
        assertEquals(identity.name, store.values[EsphomeIdentityStore.KEY_NAME])
    }

    @Test
    fun `the identity says what the device is and which API it follows`() {
        val identity = EsphomeIdentityStore(MemoryStore(), Random(1)).identity()
        assertEquals("2026.11.3", identity.esphomeVersion)
        assertEquals("Android app", identity.model)
        assertEquals("Stream Viewer", identity.manufacturer)
        assertTrue(identity.manufacturer.toByteArray().size <= 20)
    }
}
