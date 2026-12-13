package com.tpn.streamviewer.esphome.protocol

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class MessagesTest {
    private fun fieldsOf(payload: ByteArray): Map<Int, Any> {
        val reader = ProtoReader(payload)
        val found = mutableMapOf<Int, Any>()
        while (reader.nextField()) {
            found[reader.fieldNumber] = when (reader.wireType) {
                Wire.VARINT -> reader.uint32()
                Wire.LENGTH -> reader.string(1024)
                else -> {
                    reader.skip()
                    "skipped"
                }
            }
        }
        return found
    }

    @Test
    fun `the ids are the ones read from aioesphomeapi`() {
        assertEquals(1, MessageIds.HELLO_REQUEST)
        assertEquals(2, MessageIds.HELLO_RESPONSE)
        assertEquals(5, MessageIds.DISCONNECT_REQUEST)
        assertEquals(6, MessageIds.DISCONNECT_RESPONSE)
        assertEquals(7, MessageIds.PING_REQUEST)
        assertEquals(8, MessageIds.PING_RESPONSE)
        assertEquals(9, MessageIds.DEVICE_INFO_REQUEST)
        assertEquals(10, MessageIds.DEVICE_INFO_RESPONSE)
        assertEquals(11, MessageIds.LIST_ENTITIES_REQUEST)
        assertEquals(19, MessageIds.LIST_ENTITIES_DONE_RESPONSE)
        assertEquals(20, MessageIds.SUBSCRIBE_STATES_REQUEST)
        assertEquals(149, MessageIds.DEVICE_CAPABILITIES_REQUEST)
        assertEquals(150, MessageIds.DEVICE_CAPABILITIES_RESPONSE)
    }

    @Test
    fun `every message reports its own id`() {
        assertEquals(MessageIds.HELLO_REQUEST, HelloRequest("x", 1, 10).type)
        assertEquals(MessageIds.HELLO_RESPONSE, HelloResponse("sv").type)
        assertEquals(MessageIds.DISCONNECT_REQUEST, DisconnectRequest().type)
        assertEquals(MessageIds.DISCONNECT_RESPONSE, DisconnectResponse.type)
        assertEquals(MessageIds.PING_REQUEST, PingRequest.type)
        assertEquals(MessageIds.PING_RESPONSE, PingResponse.type)
        assertEquals(MessageIds.DEVICE_INFO_REQUEST, DeviceInfoRequest.type)
        assertEquals(MessageIds.DEVICE_INFO_RESPONSE, DeviceInfoResponse("sv", "AA:BB:CC:DD:EE:FF", "1").type)
        assertEquals(MessageIds.LIST_ENTITIES_REQUEST, ListEntitiesRequest.type)
        assertEquals(MessageIds.LIST_ENTITIES_DONE_RESPONSE, ListEntitiesDoneResponse.type)
        assertEquals(MessageIds.SUBSCRIBE_STATES_REQUEST, SubscribeStatesRequest.type)
        assertEquals(MessageIds.DEVICE_CAPABILITIES_REQUEST, DeviceCapabilitiesRequest.type)
        assertEquals(MessageIds.DEVICE_CAPABILITIES_RESPONSE, DeviceCapabilitiesResponse.type)
    }

    @Test
    fun `the reported API version is the one ESPHome 2026 11 reports`() {
        assertEquals(1, ApiVersion.MAJOR)
        assertEquals(19, ApiVersion.MINOR)
    }

    @Test
    fun `a hello request is read, and fields it does not know are ignored`() {
        val payload = ProtoWriter()
            .string(1, "Home Assistant", 100)
            .uint32(2, 1)
            .uint32(3, 10)
            .bool(4, true)
            .uint32(15, 99)
            .toByteArray()
        val hello = MessageDecoder.decode(MessageIds.HELLO_REQUEST, payload) as HelloRequest
        assertEquals(HelloRequest("Home Assistant", 1, 10), hello)
    }

    @Test
    fun `a hello request survives a round trip`() {
        val hello = HelloRequest("aioesphomeapi 46.34.0", 1, 20)
        assertEquals(hello, MessageDecoder.decode(hello.type, hello.encode()))
    }

    @Test
    fun `a hello request with a client name over the limit is refused`() {
        val payload = ProtoWriter().string(1, "x".repeat(1025), 2000).toByteArray()
        expectProtocolError { MessageDecoder.decode(MessageIds.HELLO_REQUEST, payload) }
    }

    @Test
    fun `a hello response has no keepalive field unless one is set`() {
        assertArrayEquals(
            bytes(0x08, 0x01, 0x10, 0x13, 0x1A, 0x01, 0x73, 0x22, 0x02, 0x73, 0x76),
            HelloResponse(name = "sv", serverInfo = "s").encode()
        )
        assertArrayEquals(
            bytes(0x08, 0x01, 0x10, 0x13, 0x1A, 0x01, 0x73, 0x22, 0x02, 0x73, 0x76, 0x28, 0x1E),
            HelloResponse(name = "sv", serverInfo = "s", keepaliveInterval = 30).encode()
        )
    }

    @Test
    fun `a hello response refuses a name that is empty or too long`() {
        expectIllegalArgument { HelloResponse(name = "") }
        HelloResponse(name = "a".repeat(31))
        expectIllegalArgument { HelloResponse(name = "a".repeat(32)) }
        expectIllegalArgument { HelloResponse(name = "sv", serverInfo = "s".repeat(33)) }
    }

    @Test
    fun `a disconnect request carries its reason`() {
        assertArrayEquals(bytes(0x08, 0x01), DisconnectRequest(1).encode())
        assertEquals(0, DisconnectRequest().encode().size)
        assertEquals(DisconnectRequest(1), MessageDecoder.decode(MessageIds.DISCONNECT_REQUEST, bytes(0x08, 0x01)))
        assertEquals(DisconnectRequest(0), MessageDecoder.decode(MessageIds.DISCONNECT_REQUEST, ByteArray(0)))
    }

    @Test
    fun `empty messages are recognised, with or without fields they ignore`() {
        val cases = listOf(
            MessageIds.DISCONNECT_RESPONSE to DisconnectResponse,
            MessageIds.PING_REQUEST to PingRequest,
            MessageIds.PING_RESPONSE to PingResponse,
            MessageIds.DEVICE_INFO_REQUEST to DeviceInfoRequest,
            MessageIds.LIST_ENTITIES_REQUEST to ListEntitiesRequest,
            MessageIds.SUBSCRIBE_STATES_REQUEST to SubscribeStatesRequest,
            MessageIds.DEVICE_CAPABILITIES_REQUEST to DeviceCapabilitiesRequest
        )
        for ((type, expected) in cases) {
            assertSame(expected, MessageDecoder.decode(type, ByteArray(0)))
            assertSame(expected, MessageDecoder.decode(type, bytes(0x78, 0x01)))
            expectProtocolError { MessageDecoder.decode(type, bytes(0x08)) }
        }
    }

    @Test
    fun `an id that is not known is ignored, not an error`() {
        val message = MessageDecoder.decode(999, bytes(1, 2, 3))
        assertTrue(message is UnknownMessage)
        assertEquals(999, message.type)
    }

    @Test
    fun `the messages the server only sends have no decoder`() {
        for (type in listOf(
            MessageIds.HELLO_RESPONSE,
            MessageIds.DEVICE_INFO_RESPONSE,
            MessageIds.LIST_ENTITIES_DONE_RESPONSE,
            MessageIds.DEVICE_CAPABILITIES_RESPONSE
        )) {
            assertTrue(MessageDecoder.decode(type, ByteArray(0)) is UnknownMessage)
        }
    }

    @Test
    fun `device info carries the fields the design note lists`() {
        val info = DeviceInfoResponse(
            name = "sv",
            macAddress = "AA:BB:CC:DD:EE:FF",
            esphomeVersion = "2026.11.3",
            compilationTime = "Dec 13 2026",
            model = "Stream Viewer",
            manufacturer = "mouldybread",
            friendlyName = "Stream Viewer",
            apiEncryptionSupported = true
        )
        assertEquals(
            mapOf<Int, Any>(
                2 to "sv",
                3 to "AA:BB:CC:DD:EE:FF",
                4 to "2026.11.3",
                5 to "Dec 13 2026",
                6 to "Stream Viewer",
                12 to "mouldybread",
                13 to "Stream Viewer",
                19 to 1
            ),
            fieldsOf(info.encode())
        )
    }

    @Test
    fun `device info leaves out what is empty or false, and never sends uses_password`() {
        val fields = fieldsOf(DeviceInfoResponse("sv", "AA:BB:CC:DD:EE:FF", "1").encode())
        assertEquals(setOf(2, 3, 4), fields.keys)
    }

    @Test
    fun `device info refuses a bad name, a bad MAC address and values over their limits`() {
        val mac = "AA:BB:CC:DD:EE:FF"
        expectIllegalArgument { DeviceInfoResponse("", mac, "1") }
        expectIllegalArgument { DeviceInfoResponse("a".repeat(32), mac, "1") }
        expectIllegalArgument { DeviceInfoResponse("sv", "aa:bb:cc:dd:ee:ff", "1") }
        expectIllegalArgument { DeviceInfoResponse("sv", "AABBCCDDEEFF", "1") }
        expectIllegalArgument { DeviceInfoResponse("sv", "AA:BB:CC:DD:EE", "1") }
        expectIllegalArgument { DeviceInfoResponse("sv", mac, "v".repeat(33)) }
        expectIllegalArgument { DeviceInfoResponse("sv", mac, "1", compilationTime = "c".repeat(26)) }
        expectIllegalArgument { DeviceInfoResponse("sv", mac, "1", model = "m".repeat(128)) }
        expectIllegalArgument { DeviceInfoResponse("sv", mac, "1", manufacturer = "m".repeat(21)) }
        expectIllegalArgument { DeviceInfoResponse("sv", mac, "1", friendlyName = "f".repeat(121)) }
        DeviceInfoResponse("a".repeat(31), mac, "v".repeat(32), model = "m".repeat(127), manufacturer = "m".repeat(20))
    }

    @Test
    fun `the messages without fields encode to nothing`() {
        for (message in listOf<Message>(
            DisconnectResponse, PingRequest, PingResponse, DeviceInfoRequest, ListEntitiesRequest,
            ListEntitiesDoneResponse, SubscribeStatesRequest, DeviceCapabilitiesRequest, DeviceCapabilitiesResponse
        )) {
            assertEquals(0, message.encode().size)
        }
    }
}
