package com.tpn.streamviewer.esphome

import com.tpn.streamviewer.security.SecretStore
import java.security.SecureRandom
import java.util.Base64
import java.util.Random

/**
 * The ESPHome Noise encryption key: 32 random bytes, kept as base64 (the form Home Assistant asks
 * for) in the same private preferences as the access code. It is made the first time it is asked
 * for and then stays the same until [regenerate]. A stored value that is not 32 bytes of base64, or
 * is all zeros (the key ESPHome reserves for a device that has none), is replaced.
 *
 * The key is never logged. [key] gives a new array each time, so a caller can wipe its copy.
 *
 * The service and the web routes each make their own store object over the same preferences, so
 * the lock is shared by every object in the process: two of them cannot both make a first key.
 */
class EsphomeKeyStore(
    private val store: SecretStore,
    private val random: Random = SecureRandom()
) {
    /** The key, made and saved when there is none. */
    fun key(): ByteArray = synchronized(LOCK) { read() ?: create() }

    /** The key as base64, for the page that shows it to the user. */
    fun keyBase64(): String {
        val key = key()
        try {
            return Base64.getEncoder().encodeToString(key)
        } finally {
            key.fill(0)
        }
    }

    /** Replaces the key. Clients that use the old one can no longer connect. */
    fun regenerate(): ByteArray = synchronized(LOCK) {
        val old = read()
        var fresh = create()
        while (old != null && old.contentEquals(fresh)) fresh = create()
        old?.fill(0)
        fresh
    }

    private fun read(): ByteArray? {
        val text = store.getString(KEY_NOISE) ?: return null
        val bytes = try {
            Base64.getDecoder().decode(text)
        } catch (e: IllegalArgumentException) {
            return null
        }
        if (bytes.size != KEY_SIZE || bytes.all { it == 0.toByte() }) return null
        return bytes
    }

    private fun create(): ByteArray {
        var bytes = ByteArray(KEY_SIZE)
        while (bytes.all { it == 0.toByte() }) random.nextBytes(bytes)
        store.putString(KEY_NOISE, Base64.getEncoder().encodeToString(bytes))
        return bytes.copyOf().also { bytes.fill(0) }
    }

    companion object {
        const val KEY_NOISE = "esphome_noise_key"
        const val KEY_SIZE = 32

        private val LOCK = Any()
    }
}
