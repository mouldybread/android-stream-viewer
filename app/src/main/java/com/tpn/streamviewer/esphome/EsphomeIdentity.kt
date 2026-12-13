package com.tpn.streamviewer.esphome

import com.tpn.streamviewer.security.SecretStore
import java.security.SecureRandom
import java.util.Random

/**
 * What this device tells Home Assistant about itself. It does not claim to be an ESP: the model
 * and manufacturer say what it is, and [esphomeVersion] is the ESPHome release whose API this
 * server follows (docs/design/esphome.md), because the field is how a client tells which API
 * a device speaks.
 */
data class DeviceIdentity(
    val name: String,
    val macAddress: String,
    val friendlyName: String = "Stream Viewer",
    val esphomeVersion: String = ESPHOME_RELEASE,
    val model: String = "Android app",
    val manufacturer: String = "Stream Viewer"
) {
    companion object {
        const val ESPHOME_RELEASE = "2026.11.3"
    }
}

/**
 * Makes the device name and MAC address once and keeps them in the same private preferences as the
 * access code, so Home Assistant sees the same device after every restart. The name is
 * `stream-viewer-` and four hex digits (a valid ESPHome device name, at most 31 characters). The
 * MAC address is random, with the locally administered bit set and the multicast bit clear, so
 * it cannot clash with a real device. A stored value that is not in that form is replaced.
 *
 * The service and the web routes each make their own store object over the same preferences, so
 * the lock is shared by every object in the process.
 */
class EsphomeIdentityStore(
    private val store: SecretStore,
    private val random: Random = SecureRandom()
) {
    fun identity(): DeviceIdentity = synchronized(LOCK) {
        val name = store.getString(KEY_NAME)?.takeIf { NAME_FORMAT.matches(it) }
            ?: newName().also { store.putString(KEY_NAME, it) }
        val mac = store.getString(KEY_MAC)?.takeIf { MAC_FORMAT.matches(it) }
            ?: newMac().also { store.putString(KEY_MAC, it) }
        DeviceIdentity(name = name, macAddress = mac)
    }

    private fun newName(): String {
        val bytes = ByteArray(2)
        random.nextBytes(bytes)
        return "stream-viewer-" + bytes.joinToString("") { "%02x".format(it) }
    }

    private fun newMac(): String {
        val bytes = ByteArray(6)
        random.nextBytes(bytes)
        bytes[0] = ((bytes[0].toInt() and 0xFE) or 0x02).toByte()
        return bytes.joinToString(":") { "%02X".format(it) }
    }

    companion object {
        const val KEY_NAME = "esphome_name"
        const val KEY_MAC = "esphome_mac"

        private val NAME_FORMAT = Regex("stream-viewer-[0-9a-f]{4}")
        private val MAC_FORMAT = Regex("[0-9A-F]{2}(:[0-9A-F]{2}){5}")
        private val LOCK = Any()
    }
}
