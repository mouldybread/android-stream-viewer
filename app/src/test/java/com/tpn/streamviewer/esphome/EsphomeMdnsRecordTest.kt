package com.tpn.streamviewer.esphome

import com.tpn.streamviewer.esphome.noise.NoiseResponder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EsphomeMdnsRecordTest {
    private val identity = DeviceIdentity(name = "stream-viewer-1a2b", macAddress = "02:AB:CD:EF:01:23")

    @Test
    fun `the record has the keys Home Assistant reads and no more`() {
        assertEquals(
            setOf("friendly_name", "version", "mac", "network", "api_encryption"),
            EsphomeMdnsRecord.txt(identity).keys
        )
    }

    @Test
    fun `the MAC address is twelve lower-case hex digits without colons`() {
        val mac = EsphomeMdnsRecord.txt(identity).getValue("mac")
        assertEquals("02abcdef0123", mac)
        assertTrue(Regex("[0-9a-f]{12}").matches(mac))
    }

    @Test
    fun `the MAC record is the one the server hello sends`() {
        val hello = com.tpn.streamviewer.esphome.noise.NoiseFrames.serverHello(identity.name, identity.macAddress)
        val text = String(hello, 1, hello.size - 1, Charsets.US_ASCII).split('\u0000')
        assertEquals(identity.name, text[0])
        assertEquals(EsphomeMdnsRecord.txt(identity).getValue("mac"), text[1])
    }

    @Test
    fun `the title, version and network come from the identity`() {
        val txt = EsphomeMdnsRecord.txt(identity)
        assertEquals("Stream Viewer", txt["friendly_name"])
        assertEquals(DeviceIdentity.ESPHOME_RELEASE, txt["version"])
        assertEquals("wifi", txt["network"])
    }

    @Test
    fun `api_encryption names the Noise protocol the server speaks`() {
        val value = EsphomeMdnsRecord.txt(identity).getValue("api_encryption")
        assertEquals("Noise_NNpsk0_25519_ChaChaPoly_SHA256", value)
        assertEquals(String(NoiseResponder.PROTOCOL_NAME, Charsets.US_ASCII), value)
    }

    @Test
    fun `without encryption there is no api_encryption`() {
        assertFalse(EsphomeMdnsRecord.txt(identity, encrypted = false).containsKey("api_encryption"))
    }

    @Test
    fun `provisioning and ESP firmware records are never sent`() {
        for (encrypted in listOf(true, false)) {
            val keys = EsphomeMdnsRecord.txt(identity, encrypted).keys
            for (absent in listOf("api_encryption_supported", "api_provisioning", "platform", "board", "config_hash")) {
                assertFalse(absent, keys.contains(absent))
            }
        }
    }

    @Test
    fun `every entry fits the 255 byte limit`() {
        for ((key, value) in EsphomeMdnsRecord.txt(identity)) {
            assertTrue(key, key.toByteArray().size + 1 + value.toByteArray().size <= EsphomeMdnsRecord.MAX_ENTRY_BYTES)
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun `an entry over 255 bytes is refused`() {
        EsphomeMdnsRecord.txt(identity.copy(friendlyName = "x".repeat(300)))
    }

    @Test
    fun `the service type is the one Home Assistant listens for`() {
        assertEquals("_esphomelib._tcp", EsphomeMdnsRecord.SERVICE_TYPE)
    }

    @Test
    fun `the generated device name is a valid DNS label and an ESPHome name`() {
        val name = identity.name
        assertTrue(name.length <= 31)
        assertTrue(Regex("[a-z0-9]([a-z0-9-]*[a-z0-9])?").matches(name))
    }
}
