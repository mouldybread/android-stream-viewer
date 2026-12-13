package com.tpn.streamviewer.esphome.noise

/**
 * X25519 (RFC 7748), written here because the platform has it only from Android 13 and the minimum
 * is Android 10. It is the TweetNaCl routine: sixteen 16-bit limbs held in longs, a Montgomery
 * ladder that swaps with a mask instead of a branch, and no table lookup that depends on the
 * scalar, so the work does not depend on the secret bits. It is checked with the RFC test vectors
 * (X25519Test). Java gives no hard guarantee of constant time; the key protects a local network
 * connection, and the ladder is the usual defence against timing on the scalar.
 */
object X25519 {
    const val KEY_SIZE = 32

    private val K121665 = LongArray(16).also {
        it[0] = 0xDB41L
        it[1] = 1L
    }
    private val BASE_POINT = ByteArray(KEY_SIZE).also { it[0] = 9 }

    /** The public key for [privateKey]. */
    fun publicKey(privateKey: ByteArray): ByteArray = scalarMult(privateKey, BASE_POINT)

    /** The scalar [scalar] times the point [point]. The scalar is clamped, as the RFC says. */
    fun scalarMult(scalar: ByteArray, point: ByteArray): ByteArray {
        require(scalar.size == KEY_SIZE) { "A scalar is 32 bytes" }
        require(point.size == KEY_SIZE) { "A point is 32 bytes" }
        val z = scalar.copyOf()
        z[31] = ((scalar[31].toInt() and 127) or 64).toByte()
        z[0] = (z[0].toInt() and 248).toByte()
        val x = unpack(point)
        val a = LongArray(16)
        val b = x.copyOf()
        val c = LongArray(16)
        val d = LongArray(16)
        val e = LongArray(16)
        val f = LongArray(16)
        a[0] = 1
        d[0] = 1
        for (i in 254 downTo 0) {
            val r = ((z[i ushr 3].toInt() shr (i and 7)) and 1).toLong()
            select(a, b, r)
            select(c, d, r)
            add(e, a, c)
            sub(a, a, c)
            add(c, b, d)
            sub(b, b, d)
            mul(d, e, e)
            mul(f, a, a)
            mul(a, c, a)
            mul(c, b, e)
            add(e, a, c)
            sub(a, a, c)
            mul(b, a, a)
            sub(c, d, f)
            mul(a, c, K121665)
            add(a, a, d)
            mul(c, c, a)
            mul(a, d, f)
            mul(d, b, x)
            mul(b, e, e)
            select(a, b, r)
            select(c, d, r)
        }
        invert(c, c)
        mul(a, a, c)
        z.fill(0)
        return pack(a)
    }

    private fun carry(o: LongArray) {
        for (i in 0 until 16) {
            o[i] += 1L shl 16
            val c = o[i] shr 16
            if (i < 15) o[i + 1] += c - 1 else o[0] += 38 * (c - 1)
            o[i] -= c shl 16
        }
    }

    /** Swaps [p] and [q] when [b] is 1, and leaves them when it is 0, without a branch. */
    private fun select(p: LongArray, q: LongArray, b: Long) {
        val mask = (b - 1).inv()
        for (i in 0 until 16) {
            val t = mask and (p[i] xor q[i])
            p[i] = p[i] xor t
            q[i] = q[i] xor t
        }
    }

    private fun pack(n: LongArray): ByteArray {
        val t = n.copyOf()
        carry(t)
        carry(t)
        carry(t)
        val m = LongArray(16)
        for (j in 0 until 2) {
            m[0] = t[0] - 0xffedL
            for (i in 1 until 15) {
                m[i] = t[i] - 0xffffL - ((m[i - 1] shr 16) and 1)
                m[i - 1] = m[i - 1] and 0xffffL
            }
            m[15] = t[15] - 0x7fffL - ((m[14] shr 16) and 1)
            val b = (m[15] shr 16) and 1
            m[14] = m[14] and 0xffffL
            select(t, m, 1 - b)
        }
        val o = ByteArray(KEY_SIZE)
        for (i in 0 until 16) {
            o[2 * i] = (t[i] and 0xff).toByte()
            o[2 * i + 1] = (t[i] shr 8).toByte()
        }
        return o
    }

    private fun unpack(n: ByteArray): LongArray {
        val o = LongArray(16)
        for (i in 0 until 16) {
            o[i] = (n[2 * i].toLong() and 0xff) + ((n[2 * i + 1].toLong() and 0xff) shl 8)
        }
        o[15] = o[15] and 0x7fffL
        return o
    }

    private fun add(o: LongArray, a: LongArray, b: LongArray) {
        for (i in 0 until 16) o[i] = a[i] + b[i]
    }

    private fun sub(o: LongArray, a: LongArray, b: LongArray) {
        for (i in 0 until 16) o[i] = a[i] - b[i]
    }

    private fun mul(o: LongArray, a: LongArray, b: LongArray) {
        val t = LongArray(31)
        for (i in 0 until 16) {
            for (j in 0 until 16) t[i + j] += a[i] * b[j]
        }
        for (i in 0 until 15) t[i] += 38 * t[i + 16]
        for (i in 0 until 16) o[i] = t[i]
        carry(o)
        carry(o)
    }

    private fun invert(o: LongArray, input: LongArray) {
        val c = input.copyOf()
        for (a in 253 downTo 0) {
            mul(c, c, c)
            if (a != 2 && a != 4) mul(c, c, input)
        }
        for (i in 0 until 16) o[i] = c[i]
    }
}
