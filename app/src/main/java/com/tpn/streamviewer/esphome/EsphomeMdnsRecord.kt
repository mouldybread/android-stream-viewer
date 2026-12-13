package com.tpn.streamviewer.esphome

import com.tpn.streamviewer.esphome.noise.NoiseResponder

/**
 * What the mDNS record of the ESPHome server says (#42, CP7). Plain Kotlin, so unit tests cover it;
 * [EsphomeMdns] puts it on the network.
 *
 * Home Assistant's ESPHome integration listens for `_esphomelib._tcp.local.`. Its zeroconf step
 * needs the `mac` record (it aborts without it), uses `friendly_name` for the title, and treats a
 * set `api_encryption` as "a key is required". The records are the ones ESPHome's `mdns` component
 * publishes for the API, less the ones that describe an ESP firmware build (`platform`, `board`,
 * `config_hash`): this app is not an ESP and does not claim to be one.
 *
 * There is no `api_encryption_supported` and no `api_provisioning`: the server always has a key and
 * never accepts the all-zero provisioning key (docs/design/esphome.md).
 */
object EsphomeMdnsRecord {
    const val SERVICE_TYPE = "_esphomelib._tcp"

    /** The value ESPHome gives `api_encryption`: the name of the Noise protocol the server speaks. */
    val NOISE_PROTOCOL: String = String(NoiseResponder.PROTOCOL_NAME, Charsets.US_ASCII)

    /** One TXT entry (`key=value`) is at most 255 bytes (RFC 6763, section 6.1). */
    const val MAX_ENTRY_BYTES = 255

    /** The MAC address as ESPHome publishes it: 12 lower-case hex digits, no colons. */
    fun macHex(macAddress: String): String = macAddress.replace(":", "").lowercase()

    /**
     * The TXT records for [identity]. [encrypted] is true when a client needs the key, which is
     * always so for this server.
     */
    fun txt(identity: DeviceIdentity, encrypted: Boolean = true): Map<String, String> {
        val records = linkedMapOf(
            "friendly_name" to identity.friendlyName,
            "version" to identity.esphomeVersion,
            "mac" to macHex(identity.macAddress),
            "network" to "wifi"
        )
        if (encrypted) records["api_encryption"] = NOISE_PROTOCOL
        for ((key, value) in records) {
            val size = key.toByteArray(Charsets.UTF_8).size + 1 + value.toByteArray(Charsets.UTF_8).size
            require(size <= MAX_ENTRY_BYTES) { "The TXT record $key is too long" }
        }
        return records
    }
}
