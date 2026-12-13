package com.tpn.streamviewer.esphome.noise

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/** The test vectors of RFC 7748, sections 5.2 and 6.1. */
class X25519Test {
    @Test
    fun `the first vector of section 5_2`() {
        val scalar = hex("a546e36bf0527c9d3b16154b82465edd62144c0ac1fc5a18506a2244ba449ac4")
        val point = hex("e6db6867583030db3594c1a424b15f7c726624ec26b3353b10a903a6d0ab1c4c")
        assertArrayEquals(
            hex("c3da55379de9c6908e94ea4df28d084f32eccf03491c71f754b4075577a28552"),
            X25519.scalarMult(scalar, point)
        )
    }

    @Test
    fun `the second vector of section 5_2`() {
        val scalar = hex("4b66e9d4d1b4673c5ad22691957d6af5c11b6421e0ea01d42ca4169e7918ba0d")
        val point = hex("e5210f12786811d3f4b7959d0538ae2c31dbe7106fc03c3efc4cd549c715a493")
        assertArrayEquals(
            hex("95cbde9476e8907d7aade45cb4b873f88b595a68799fa152e6f8f7647aac7957"),
            X25519.scalarMult(scalar, point)
        )
    }

    @Test
    fun `one and a thousand iterations of the loop in section 5_2`() {
        var k = ByteArray(32).also { it[0] = 9 }
        var u = k.copyOf()
        for (i in 1..1000) {
            val next = X25519.scalarMult(k, u)
            u = k
            k = next
            if (i == 1) {
                assertArrayEquals(hex("422c8e7a6227d7bca1350b3e2bb7279f7897b87bb6854b783c60e80311ae3079"), k)
            }
        }
        assertArrayEquals(hex("684cf59ba83309552800ef566f2f4d3c1c3887c49360e3875f2eb94d99532c51"), k)
    }

    @Test
    fun `the key agreement of section 6_1`() {
        val alice = hex("77076d0a7318a57d3c16c17251b26645df4c2f87ebc0992ab177fba51db92c2a")
        val bob = hex("5dab087e624a8a4b79e17f8b83800ee66f3bb1292618b6fd1c2f8b27ff88e0eb")
        val alicePublic = X25519.publicKey(alice)
        val bobPublic = X25519.publicKey(bob)
        assertArrayEquals(hex("8520f0098930a754748b7ddcb43ef75a0dbf3a0d26381af4eba4a98eaa9b4e6a"), alicePublic)
        assertArrayEquals(hex("de9edb7d7b7dc1b4d35b61c2ece435373f8343c85b78674dadfc7e146f882b4f"), bobPublic)
        val shared = hex("4a5d9d5ba4ce2de1728e3bf480350f25e07e21c947d19e3376f09b3c1e161742")
        assertArrayEquals(shared, X25519.scalarMult(alice, bobPublic))
        assertArrayEquals(shared, X25519.scalarMult(bob, alicePublic))
    }

    @Test
    fun `the input arrays are not changed`() {
        val scalar = ByteArray(32) { 0xFF.toByte() }
        val point = hex("e6db6867583030db3594c1a424b15f7c726624ec26b3353b10a903a6d0ab1c4c")
        X25519.scalarMult(scalar, point)
        assertEquals(32, scalar.count { it == 0xFF.toByte() })
    }

    @Test
    fun `a wrong size is refused`() {
        assertThrows(IllegalArgumentException::class.java) { X25519.publicKey(ByteArray(31)) }
        assertThrows(IllegalArgumentException::class.java) { X25519.scalarMult(ByteArray(32), ByteArray(33)) }
    }
}
