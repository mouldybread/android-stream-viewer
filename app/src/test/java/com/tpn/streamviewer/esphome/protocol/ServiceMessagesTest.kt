package com.tpn.streamviewer.esphome.protocol

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ServiceMessagesTest {
    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

    @Test
    fun `the ids are the ones in api proto at the tag`() {
        assertEquals(41, ServiceMessageIds.LIST_SERVICES)
        assertEquals(42, ServiceMessageIds.EXECUTE_SERVICE)
        assertEquals(41, ListEntitiesServicesResponse("a", 1).type)
        assertEquals(42, ExecuteServiceRequest(1).type)
    }

    @Test
    fun `a service listing has these exact bytes`() {
        val message = ListEntitiesServicesResponse(
            name = "go",
            key = 0x04030201,
            args = listOf(ServiceArgument("n", ServiceArgType.INT, optional = true)),
            description = "d"
        )
        val expected = bytes(
            0x0a, 0x02, 0x67, 0x6f, // 1 name
            0x15, 0x01, 0x02, 0x03, 0x04, // 2 key, fixed32
            0x1a, 0x07, // 3 args, 7 bytes
            0x0a, 0x01, 0x6e, 0x10, 0x01, 0x28, 0x01, // name n, type 1, optional
            0x2a, 0x01, 0x64 // 5 description
        )
        assertArrayEquals(expected, message.encode())
    }

    @Test
    fun `a supports_response of none is not written`() {
        val payload = ListEntitiesServicesResponse("go", 1).encode()
        val reader = ProtoReader(payload)
        val fields = mutableListOf<Int>()
        while (reader.nextField()) {
            fields.add(reader.fieldNumber)
            reader.skip()
        }
        assertEquals(listOf(1, 2), fields)
    }

    @Test
    fun `a service call is read from these exact bytes`() {
        val payload = bytes(
            0x0d, 0x01, 0x02, 0x03, 0x04, // 1 key
            0x12, 0x02, 0x28, 0x05, // 2 arg: int_ 5 is -3 in zigzag
            0x12, 0x04, 0x22, 0x02, 0x68, 0x69, // 2 arg: string hi
            0x12, 0x00, // 2 arg: empty, every value zero
            0x18, 0x07, // 3 call_id
            0x20, 0x01 // 4 return_response
        )
        val request = ExecuteServiceRequest.decode(payload)
        assertEquals(0x04030201, request.key)
        assertEquals(3, request.args.size)
        assertEquals(-3, request.args[0].intValue)
        assertEquals("hi", request.args[1].stringValue)
        assertEquals(ExecuteServiceArgument(), request.args[2])
        assertEquals(7, request.callId)
        assertTrue(request.returnResponse)
    }

    @Test
    fun `an empty argument keeps its place when a call is written and read`() {
        val request = ExecuteServiceRequest(
            key = 5,
            args = listOf(
                ExecuteServiceArgument(),
                ExecuteServiceArgument(boolValue = true, intValue = -3, floatValue = 1.5f, stringValue = "x"),
                ExecuteServiceArgument()
            )
        )
        assertEquals(request, ExecuteServiceRequest.decode(request.encode()))
    }

    @Test
    fun `the extremes of a signed number survive`() {
        for (value in listOf(0, 1, -1, 300, -300, Int.MAX_VALUE, Int.MIN_VALUE)) {
            val arg = ExecuteServiceArgument(intValue = value)
            assertEquals(value, ExecuteServiceArgument.decode(arg.encode()).intValue)
        }
    }

    @Test
    fun `the legacy int and the arrays are skipped`() {
        val legacy = bytes(0x10, 0x05)
        assertEquals(ExecuteServiceArgument(), ExecuteServiceArgument.decode(legacy))
        val array = bytes(0x30, 0x01, 0x22, 0x01, 0x61)
        assertEquals(ExecuteServiceArgument(stringValue = "a"), ExecuteServiceArgument.decode(array))
    }

    @Test(expected = ProtocolException::class)
    fun `a call with more arguments than the limit is not valid`() {
        val payload = ByteArray(2 * (MAX_SERVICE_ARGS + 1)) { if (it % 2 == 0) 0x12 else 0x00 }
        ExecuteServiceRequest.decode(payload)
    }

    @Test(expected = ProtocolException::class)
    fun `a text value over the limit is not valid`() {
        val payload = bytes(0x22, 0x80, 0x02) + ByteArray(256) { 0x61 }
        ExecuteServiceArgument.decode(payload)
    }

    @Test(expected = ProtocolException::class)
    fun `a text value that is not utf-8 is not valid`() {
        ExecuteServiceArgument.decode(bytes(0x22, 0x01, 0xff))
    }

    @Test
    fun `only the call is read by the decoder`() {
        assertTrue(ServiceMessageDecoder.decode(42, bytes(0x0d, 1, 0, 0, 0)) is ExecuteServiceRequest)
        assertNull(ServiceMessageDecoder.decode(41, ByteArray(0)))
        assertNull(ServiceMessageDecoder.decode(33, ByteArray(0)))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `a listing with more arguments than the limit cannot be built`() {
        val args = (1..MAX_SERVICE_ARGS + 1).map { ServiceArgument("a$it", ServiceArgType.BOOL) }
        ListEntitiesServicesResponse("go", 1, args)
    }
}
