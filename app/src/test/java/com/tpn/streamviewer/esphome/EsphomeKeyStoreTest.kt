package com.tpn.streamviewer.esphome

import com.tpn.streamviewer.security.SecretStore
import java.util.Base64
import java.util.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EsphomeKeyStoreTest {
    private class MapStore : SecretStore {
        val map = HashMap<String, String>()
        override fun getString(key: String): String? = map[key]
        override fun putString(key: String, value: String) {
            map[key] = value
        }
        override fun remove(key: String) {
            map.remove(key)
        }
    }

    /** Fills each request with the next byte of [fills]; the last one repeats. */
    private class SequenceRandom(private vararg val fills: Int) : Random() {
        private var next = 0
        override fun nextBytes(bytes: ByteArray) {
            val value = fills[minOf(next, fills.size - 1)]
            next++
            bytes.fill(value.toByte())
        }
    }

    @Test
    fun `the first call makes a 32-byte key and saves it as base64`() {
        val store = MapStore()
        val key = EsphomeKeyStore(store).key()
        assertEquals(32, key.size)
        assertFalse(key.all { it == 0.toByte() })
        assertArrayEquals(key, Base64.getDecoder().decode(store.map[EsphomeKeyStore.KEY_NOISE]))
    }

    @Test
    fun `the key stays the same between calls and between store objects`() {
        val store = MapStore()
        val first = EsphomeKeyStore(store).key()
        assertArrayEquals(first, EsphomeKeyStore(store).key())
        assertEquals(Base64.getEncoder().encodeToString(first), EsphomeKeyStore(store).keyBase64())
    }

    @Test
    fun `changing the returned array does not change the key`() {
        val keys = EsphomeKeyStore(MapStore())
        val copy = keys.key()
        val original = copy.copyOf()
        copy.fill(0)
        assertArrayEquals(original, keys.key())
    }

    @Test
    fun `a random source that gives zeros is asked again`() {
        val key = EsphomeKeyStore(MapStore(), SequenceRandom(0, 0, 5)).key()
        assertTrue(key.all { it == 5.toByte() })
    }

    @Test
    fun `regenerate makes a different key and keeps it`() {
        val store = MapStore()
        val keys = EsphomeKeyStore(store, SequenceRandom(5, 5, 6))
        val first = keys.key()
        val second = keys.regenerate()
        assertFalse(first.contentEquals(second))
        assertArrayEquals(second, keys.key())
        assertArrayEquals(second, EsphomeKeyStore(store).key())
    }

    @Test
    fun `a stored value that is not a valid key is replaced`() {
        val zeros = Base64.getEncoder().encodeToString(ByteArray(32))
        val short = Base64.getEncoder().encodeToString(ByteArray(16) { 1 })
        for (bad in listOf("not base64 !!", zeros, short, "")) {
            val store = MapStore().also { it.putString(EsphomeKeyStore.KEY_NOISE, bad) }
            val key = EsphomeKeyStore(store).key()
            assertEquals(32, key.size)
            assertFalse(key.all { it == 0.toByte() })
            assertNotEquals(bad, store.map[EsphomeKeyStore.KEY_NOISE])
        }
    }
}
