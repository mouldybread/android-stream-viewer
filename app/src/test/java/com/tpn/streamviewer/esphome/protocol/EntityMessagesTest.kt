package com.tpn.streamviewer.esphome.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EntityMessagesTest {
    private fun fieldsOf(payload: ByteArray): Map<Int, Any> {
        val reader = ProtoReader(payload)
        val found = mutableMapOf<Int, Any>()
        while (reader.nextField()) {
            found[reader.fieldNumber] = when (reader.wireType) {
                Wire.VARINT -> reader.uint32()
                Wire.LENGTH -> reader.string(1024)
                Wire.FIXED32 -> reader.fixed32()
                else -> {
                    reader.skip()
                    "skipped"
                }
            }
        }
        return found
    }

    private val header = EntityHeader("stop", 0x01020304, "Stop", icon = "mdi:stop", category = EntityCategory.CONFIG)

    @Test
    fun `the ids are the ones in api proto at the tag`() {
        assertEquals(12, EntityMessageIds.LIST_BINARY_SENSOR)
        assertEquals(17, EntityMessageIds.LIST_SWITCH)
        assertEquals(18, EntityMessageIds.LIST_TEXT_SENSOR)
        assertEquals(21, EntityMessageIds.BINARY_SENSOR_STATE)
        assertEquals(26, EntityMessageIds.SWITCH_STATE)
        assertEquals(27, EntityMessageIds.TEXT_SENSOR_STATE)
        assertEquals(33, EntityMessageIds.SWITCH_COMMAND)
        assertEquals(49, EntityMessageIds.LIST_NUMBER)
        assertEquals(50, EntityMessageIds.NUMBER_STATE)
        assertEquals(51, EntityMessageIds.NUMBER_COMMAND)
        assertEquals(52, EntityMessageIds.LIST_SELECT)
        assertEquals(53, EntityMessageIds.SELECT_STATE)
        assertEquals(54, EntityMessageIds.SELECT_COMMAND)
        assertEquals(61, EntityMessageIds.LIST_BUTTON)
        assertEquals(62, EntityMessageIds.BUTTON_COMMAND)
    }

    @Test
    fun `every message reports its own id`() {
        assertEquals(12, ListEntitiesBinarySensorResponse(header).type)
        assertEquals(17, ListEntitiesSwitchResponse(header).type)
        assertEquals(18, ListEntitiesTextSensorResponse(header).type)
        assertEquals(49, ListEntitiesNumberResponse(header, 0f, 1f, 1f).type)
        assertEquals(52, ListEntitiesSelectResponse(header, listOf("a")).type)
        assertEquals(61, ListEntitiesButtonResponse(header).type)
        assertEquals(21, BinarySensorStateResponse(1, true).type)
        assertEquals(26, SwitchStateResponse(1, true).type)
        assertEquals(27, TextSensorStateResponse(1, "a").type)
        assertEquals(50, NumberStateResponse(1, 1f).type)
        assertEquals(53, SelectStateResponse(1, "a").type)
        assertEquals(33, SwitchCommandRequest(1, true).type)
        assertEquals(51, NumberCommandRequest(1, 1f).type)
        assertEquals(54, SelectCommandRequest(1, "a").type)
        assertEquals(62, ButtonCommandRequest(1).type)
    }

    @Test
    fun `a state message is the key as fixed32, then the fields`() {
        assertArrayEq(bytes(0x0D, 0x01, 0x02, 0x03, 0x04, 0x10, 0x01), BinarySensorStateResponse(0x04030201, true).encode())
        assertArrayEq(bytes(0x0D, 0x01, 0x00, 0x00, 0x00), BinarySensorStateResponse(1, false).encode())
        assertArrayEq(bytes(0x0D, 0x01, 0x00, 0x00, 0x00, 0x20, 0x01), SwitchStateResponse(1, false, missingState = true).encode())
        assertArrayEq(bytes(0x0D, 0x01, 0x00, 0x00, 0x00, 0x10, 0x01), SwitchStateResponse(1, true).encode())
        assertArrayEq(bytes(0x0D, 0x01, 0x00, 0x00, 0x00, 0x12, 0x02, 0x6F, 0x6B), TextSensorStateResponse(1, "ok").encode())
        assertArrayEq(bytes(0x0D, 0x01, 0x00, 0x00, 0x00), TextSensorStateResponse(1, "").encode())
        assertArrayEq(bytes(0x0D, 0x01, 0x00, 0x00, 0x00, 0x15, 0x00, 0x00, 0x80, 0x3F), NumberStateResponse(1, 1.0f).encode())
        assertArrayEq(bytes(0x0D, 0x01, 0x00, 0x00, 0x00, 0x12, 0x02, 0x6F, 0x6B, 0x18, 0x01), SelectStateResponse(1, "ok", missingState = true).encode())
    }

    private fun assertArrayEq(expected: ByteArray, actual: ByteArray) {
        org.junit.Assert.assertArrayEquals(expected, actual)
    }

    @Test
    fun `a button is listed with the field numbers at the tag`() {
        assertEquals(
            mapOf<Int, Any>(1 to "stop", 2 to 0x01020304, 3 to "Stop", 5 to "mdi:stop", 7 to 1),
            fieldsOf(ListEntitiesButtonResponse(header).encode())
        )
        assertEquals(
            mapOf<Int, Any>(1 to "stop", 2 to 0x01020304, 3 to "Stop", 5 to "mdi:stop", 6 to 1, 7 to 1, 8 to "restart"),
            fieldsOf(ListEntitiesButtonResponse(header.copy(disabledByDefault = true), "restart").encode())
        )
    }

    @Test
    fun `a binary sensor is listed with the field numbers at the tag`() {
        val info = ListEntitiesBinarySensorResponse(
            EntityHeader("burn", 5, "Burn", category = EntityCategory.DIAGNOSTIC, disabledByDefault = true),
            deviceClass = "running",
            isStatusBinarySensor = true
        )
        assertEquals(
            mapOf<Int, Any>(1 to "burn", 2 to 5, 3 to "Burn", 5 to "running", 6 to 1, 7 to 1, 9 to 2),
            fieldsOf(info.encode())
        )
        assertEquals(mapOf<Int, Any>(1 to "stop", 2 to 0x01020304, 3 to "Stop", 8 to "mdi:stop", 9 to 1), fieldsOf(ListEntitiesBinarySensorResponse(header).encode()))
    }

    @Test
    fun `a switch is listed with the field numbers at the tag`() {
        val info = ListEntitiesSwitchResponse(header, assumedState = true, deviceClass = "switch")
        assertEquals(
            mapOf<Int, Any>(1 to "stop", 2 to 0x01020304, 3 to "Stop", 5 to "mdi:stop", 6 to 1, 8 to 1, 9 to "switch"),
            fieldsOf(info.encode())
        )
    }

    @Test
    fun `a text sensor is listed with the field numbers at the tag`() {
        val info = ListEntitiesTextSensorResponse(
            EntityHeader("p", 9, "P", category = EntityCategory.DIAGNOSTIC, disabledByDefault = true),
            deviceClass = "enum"
        )
        assertEquals(mapOf<Int, Any>(1 to "p", 2 to 9, 3 to "P", 6 to 1, 7 to 2, 8 to "enum"), fieldsOf(info.encode()))
    }

    @Test
    fun `a number is listed with the field numbers at the tag`() {
        val info = ListEntitiesNumberResponse(
            header,
            minValue = 5f,
            maxValue = 3600f,
            step = 1f,
            unitOfMeasurement = "s",
            mode = NumberMode.BOX
        )
        assertEquals(
            mapOf<Int, Any>(
                1 to "stop", 2 to 0x01020304, 3 to "Stop", 5 to "mdi:stop",
                6 to 5f.toRawBits(), 7 to 3600f.toRawBits(), 8 to 1f.toRawBits(),
                10 to 1, 11 to "s", 12 to 1
            ),
            fieldsOf(info.encode())
        )
    }

    @Test
    fun `a select is listed with each option as field 6`() {
        val info = ListEntitiesSelectResponse(header, listOf("None", "HALL"))
        val reader = ProtoReader(info.encode())
        val options = mutableListOf<String>()
        val others = mutableMapOf<Int, Any>()
        while (reader.nextField()) {
            when (reader.fieldNumber) {
                6 -> options.add(reader.string(1024))
                2 -> others[2] = reader.fixed32()
                1, 3, 5 -> others[reader.fieldNumber] = reader.string(1024)
                8 -> others[8] = reader.uint32()
                else -> reader.skip()
            }
        }
        assertEquals(listOf("None", "HALL"), options)
        assertEquals(mapOf<Int, Any>(1 to "stop", 2 to 0x01020304, 3 to "Stop", 5 to "mdi:stop", 8 to 1), others)
    }

    @Test
    fun `a select refuses an empty option, and values over the limits are not written`() {
        expectIllegalArgument { ListEntitiesSelectResponse(header, listOf("a", "")) }
        expectIllegalArgument { ListEntitiesButtonResponse(EntityHeader("x".repeat(121), 1, "n")).encode() }
        expectIllegalArgument { ListEntitiesButtonResponse(EntityHeader("x", 1, "n".repeat(121))).encode() }
        expectIllegalArgument { ListEntitiesButtonResponse(EntityHeader("x", 1, "n", icon = "i".repeat(64))).encode() }
        expectIllegalArgument { TextSensorStateResponse(1, "t".repeat(256)).encode() }
        expectIllegalArgument { EntityHeader("", 1, "n") }
        expectIllegalArgument { EntityHeader("x", 1, "") }
    }

    @Test
    fun `commands survive a round trip through the decoder`() {
        val cases = listOf<EntityCommand>(
            SwitchCommandRequest(7, true),
            SwitchCommandRequest(7, false),
            NumberCommandRequest(7, 12.5f),
            SelectCommandRequest(7, "HALL"),
            ButtonCommandRequest(7)
        )
        for (command in cases) {
            assertEquals(command, EntityCommandDecoder.decode(command.type, command.encode()))
        }
    }

    @Test
    fun `the device id field of a command is ignored`() {
        val withDevice = ProtoWriter().fixed32(1, 7).bool(2, true).uint32(3, 5).toByteArray()
        assertEquals(SwitchCommandRequest(7, true), EntityCommandDecoder.decode(EntityMessageIds.SWITCH_COMMAND, withDevice))
        val button = ProtoWriter().fixed32(1, 7).uint32(2, 5).toByteArray()
        assertEquals(ButtonCommandRequest(7), EntityCommandDecoder.decode(EntityMessageIds.BUTTON_COMMAND, button))
    }

    @Test
    fun `only commands are decoded`() {
        assertNull(EntityCommandDecoder.decode(MessageIds.PING_REQUEST, ByteArray(0)))
        assertNull(EntityCommandDecoder.decode(EntityMessageIds.SWITCH_STATE, ByteArray(0)))
        assertNull(EntityCommandDecoder.decode(EntityMessageIds.LIST_BUTTON, ByteArray(0)))
        assertNull(EntityCommandDecoder.decode(999, ByteArray(0)))
    }

    @Test
    fun `a command with a wrong wire type or a too long value is refused`() {
        val keyAsVarint = ProtoWriter().uint32(1, 5).toByteArray()
        expectProtocolError { EntityCommandDecoder.decode(EntityMessageIds.SWITCH_COMMAND, keyAsVarint) }
        expectProtocolError { EntityCommandDecoder.decode(EntityMessageIds.BUTTON_COMMAND, keyAsVarint) }
        val stateAsVarint = ProtoWriter().fixed32(1, 5).uint32(2, 3).toByteArray()
        expectProtocolError { EntityCommandDecoder.decode(EntityMessageIds.NUMBER_COMMAND, stateAsVarint) }
        expectProtocolError { EntityCommandDecoder.decode(EntityMessageIds.SELECT_COMMAND, stateAsVarint) }
        val tooLong = ProtoWriter().fixed32(1, 5).string(2, "s".repeat(256), 1000).toByteArray()
        expectProtocolError { EntityCommandDecoder.decode(EntityMessageIds.SELECT_COMMAND, tooLong) }
        expectProtocolError { EntityCommandDecoder.decode(EntityMessageIds.SWITCH_COMMAND, bytes(0x0D, 0x01)) }
    }

    @Test
    fun `a command ignores fields it does not know`() {
        val payload = ProtoWriter().fixed32(1, 7).bool(2, true).uint32(15, 99).toByteArray()
        assertEquals(SwitchCommandRequest(7, true), EntityCommandDecoder.decode(EntityMessageIds.SWITCH_COMMAND, payload))
    }
}
