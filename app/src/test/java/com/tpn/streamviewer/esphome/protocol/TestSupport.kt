package com.tpn.streamviewer.esphome.protocol

import org.junit.Assert.fail

/** Bytes from ints, so a test can write 0x96 without a cast. */
fun bytes(vararg values: Int): ByteArray = ByteArray(values.size) { values[it].toByte() }

fun expectProtocolError(block: () -> Unit) {
    try {
        block()
    } catch (e: ProtocolException) {
        return
    }
    fail("Expected a ProtocolException")
}

fun expectIllegalArgument(block: () -> Unit) {
    try {
        block()
    } catch (e: IllegalArgumentException) {
        return
    }
    fail("Expected an IllegalArgumentException")
}
