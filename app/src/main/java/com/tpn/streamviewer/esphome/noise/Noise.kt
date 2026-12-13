package com.tpn.streamviewer.esphome.noise

import java.io.InputStream
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * A failure of the Noise handshake or of an encrypted frame. [rejectReason], when it is not null,
 * is the text ESPHome sends back to the client in a reject frame for this failure (the reasons are
 * those of api_frame_helper_noise.cpp at 2026.11.3). The text never holds a secret.
 */
class NoiseException(message: String, val rejectReason: String? = null) : Exception(message)

/** The reject texts. Clients match "Handshake MAC failure" to say that the key is wrong. */
object NoiseReject {
    const val MAC_FAILURE = "Handshake MAC failure"
    const val BAD_INDICATOR = "Bad indicator byte"
    const val BAD_LENGTH = "Bad handshake packet len"
    const val EMPTY = "Empty handshake message"
    const val BAD_STATUS = "Bad handshake error byte"
}

/** ChaCha20-Poly1305 as Noise uses it: a 96-bit nonce of four zero bytes and the counter, little-endian. */
internal object ChaChaPoly {
    const val KEY_SIZE = 32
    const val TAG_SIZE = 16

    private fun nonce(counter: Long): ByteArray {
        val n = ByteArray(12)
        for (i in 0 until 8) n[4 + i] = (counter ushr (8 * i)).toByte()
        return n
    }

    private fun cipher(mode: Int, key: ByteArray, counter: Long, ad: ByteArray): Cipher {
        // A new Cipher each time: the platform refuses to reuse a key and nonce on one instance.
        val cipher = Cipher.getInstance("ChaCha20-Poly1305")
        cipher.init(mode, SecretKeySpec(key, "ChaCha20"), IvParameterSpec(nonce(counter)))
        if (ad.isNotEmpty()) cipher.updateAAD(ad)
        return cipher
    }

    fun encrypt(key: ByteArray, counter: Long, ad: ByteArray, plaintext: ByteArray): ByteArray =
        cipher(Cipher.ENCRYPT_MODE, key, counter, ad).doFinal(plaintext)

    fun decrypt(key: ByteArray, counter: Long, ad: ByteArray, ciphertext: ByteArray): ByteArray {
        if (ciphertext.size < TAG_SIZE) throw NoiseException("Ciphertext is too short", NoiseReject.MAC_FAILURE)
        try {
            return cipher(Cipher.DECRYPT_MODE, key, counter, ad).doFinal(ciphertext)
        } catch (e: GeneralSecurityException) {
            throw NoiseException("Decryption failed", NoiseReject.MAC_FAILURE)
        }
    }
}

/** The Noise SymmetricState (revision 34) for SHA-256 and ChaChaPoly. */
internal class NoiseSymmetric(protocolName: ByteArray) {
    var h: ByteArray = if (protocolName.size <= 32) protocolName.copyOf(32) else sha256(protocolName)
        private set
    private var ck: ByteArray = h
    private var k: ByteArray? = null
    private var n = 0L

    fun mixHash(data: ByteArray) {
        h = sha256(h + data)
    }

    fun mixKey(inputKeyMaterial: ByteArray) {
        val out = hkdf(ck, inputKeyMaterial, 2)
        ck = out[0]
        k = out[1]
        n = 0
    }

    fun mixKeyAndHash(inputKeyMaterial: ByteArray) {
        val out = hkdf(ck, inputKeyMaterial, 3)
        ck = out[0]
        mixHash(out[1])
        k = out[2]
        n = 0
    }

    fun encryptAndHash(plaintext: ByteArray): ByteArray {
        val key = k
        val ciphertext = if (key == null) plaintext else ChaChaPoly.encrypt(key, n, h, plaintext)
        if (key != null) n++
        mixHash(ciphertext)
        return ciphertext
    }

    fun decryptAndHash(ciphertext: ByteArray): ByteArray {
        val key = k
        // The counter moves only after the tag has been checked (Noise, DecryptWithAd).
        val plaintext = if (key == null) ciphertext else ChaChaPoly.decrypt(key, n, h, ciphertext)
        if (key != null) n++
        mixHash(ciphertext)
        return plaintext
    }

    /** The two transport keys: the first is the initiator's sending key. */
    fun split(): Pair<ByteArray, ByteArray> {
        val out = hkdf(ck, ByteArray(0), 2)
        return out[0] to out[1]
    }

    companion object {
        fun sha256(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(data)

        fun hmac(key: ByteArray, data: ByteArray): ByteArray {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(key, "HmacSHA256"))
            return mac.doFinal(data)
        }

        fun hkdf(chainingKey: ByteArray, inputKeyMaterial: ByteArray, outputs: Int): List<ByteArray> {
            val temp = hmac(chainingKey, inputKeyMaterial)
            val o1 = hmac(temp, byteArrayOf(1))
            val o2 = hmac(temp, o1 + byteArrayOf(2))
            if (outputs == 2) return listOf(o1, o2)
            return listOf(o1, o2, hmac(temp, o2 + byteArrayOf(3)))
        }
    }
}

/** The two ciphers of an encrypted connection. Each direction has its own key and counter. */
class NoiseTransport(private val sendKey: ByteArray, private val receiveKey: ByteArray) {
    private var sendCounter = 0L
    private var receiveCounter = 0L

    @Synchronized
    fun encrypt(plaintext: ByteArray): ByteArray {
        if (sendCounter < 0) throw NoiseException("The send counter is used up")
        val ciphertext = ChaChaPoly.encrypt(sendKey, sendCounter, ByteArray(0), plaintext)
        sendCounter++
        return ciphertext
    }

    /** The counter moves only after the tag has been checked, so a forged frame cannot use up a value. */
    @Synchronized
    fun decrypt(ciphertext: ByteArray): ByteArray {
        if (receiveCounter < 0) throw NoiseException("The receive counter is used up")
        val plaintext = ChaChaPoly.decrypt(receiveKey, receiveCounter, ByteArray(0), ciphertext)
        receiveCounter++
        return plaintext
    }
}

/**
 * The responder of Noise_NNpsk0_25519_ChaChaPoly_SHA256, the pattern ESPHome uses:
 * `-> psk, e` and `<- e, ee`, with no payload. [prologue] is what ESPHome builds from the client
 * hello (see [NoiseFrames.prologue]). The caller reads one message, writes one, and splits.
 * [ephemeralPrivate] is for tests; the default is a new random key.
 */
class NoiseResponder(
    psk: ByteArray,
    prologue: ByteArray,
    private val ephemeralPrivate: ByteArray = randomKey()
) {
    private var pendingPsk: ByteArray? = psk.copyOf()
    private val sym = NoiseSymmetric(PROTOCOL_NAME)
    private var remoteEphemeral: ByteArray? = null
    private var step = STEP_READ

    init {
        require(psk.size == ChaChaPoly.KEY_SIZE) { "The key is 32 bytes" }
        require(psk.any { it != 0.toByte() }) { "The all-zero key is not a key" }
        sym.mixHash(prologue)
    }

    /** Reads the client's message: its ephemeral key and a tag, with an empty payload. */
    fun readMessage(message: ByteArray) {
        if (step != STEP_READ) throw NoiseException("Bad handshake step")
        step = STEP_FAILED
        if (message.size < X25519.KEY_SIZE + ChaChaPoly.TAG_SIZE) {
            throw NoiseException("The handshake message is too short", NoiseReject.BAD_LENGTH)
        }
        val psk = pendingPsk ?: throw NoiseException("Bad handshake step")
        pendingPsk = null
        sym.mixKeyAndHash(psk)
        psk.fill(0)
        val re = message.copyOfRange(0, X25519.KEY_SIZE)
        sym.mixHash(re)
        sym.mixKey(re)
        sym.decryptAndHash(message.copyOfRange(X25519.KEY_SIZE, message.size))
        remoteEphemeral = re
        step = STEP_WRITE
    }

    /** The reply: this side's ephemeral key and a tag. */
    fun writeMessage(): ByteArray {
        if (step != STEP_WRITE) throw NoiseException("Bad handshake step")
        step = STEP_FAILED
        val re = remoteEphemeral ?: throw NoiseException("Bad handshake step")
        val e = X25519.publicKey(ephemeralPrivate)
        sym.mixHash(e)
        sym.mixKey(e)
        val shared = X25519.scalarMult(ephemeralPrivate, re)
        if (shared.all { it == 0.toByte() }) throw NoiseException("The key agreement failed", NoiseReject.MAC_FAILURE)
        sym.mixKey(shared)
        shared.fill(0)
        val message = e + sym.encryptAndHash(ByteArray(0))
        step = STEP_SPLIT
        return message
    }

    /** The transport ciphers. This side sends with the second key and reads with the first. */
    fun split(): NoiseTransport {
        if (step != STEP_SPLIT) throw NoiseException("Bad handshake step")
        step = STEP_FAILED
        val (initiatorToResponder, responderToInitiator) = sym.split()
        ephemeralPrivate.fill(0)
        return NoiseTransport(sendKey = responderToInitiator, receiveKey = initiatorToResponder)
    }

    companion object {
        val PROTOCOL_NAME: ByteArray = "Noise_NNpsk0_25519_ChaChaPoly_SHA256".toByteArray(Charsets.US_ASCII)

        private const val STEP_READ = 0
        private const val STEP_WRITE = 1
        private const val STEP_SPLIT = 2
        private const val STEP_FAILED = 3

        fun randomKey(): ByteArray = ByteArray(X25519.KEY_SIZE).also { SecureRandom().nextBytes(it) }
    }
}

/** The frame of an encrypted connection: `0x01`, a 16-bit big-endian size, then the payload. */
object NoiseFrames {
    const val INDICATOR = 1
    const val HEADER_SIZE = 3
    const val HANDSHAKE_OK = 0
    const val HANDSHAKE_REJECT = 1

    /** ESPHome's limit for a handshake frame. */
    const val MAX_HANDSHAKE_PAYLOAD = 128

    /** ESPHome's limit for an encrypted data frame on an ESP32 and other platforms. */
    const val MAX_DATA_PAYLOAD = 32768

    private val PROLOGUE_INIT = "NoiseAPIInit".toByteArray(Charsets.US_ASCII)

    fun frame(payload: ByteArray): ByteArray {
        require(payload.size <= 0xFFFF) { "A frame holds at most 65535 bytes" }
        val out = ByteArray(HEADER_SIZE + payload.size)
        out[0] = INDICATOR.toByte()
        out[1] = (payload.size ushr 8).toByte()
        out[2] = payload.size.toByte()
        payload.copyInto(out, HEADER_SIZE)
        return out
    }

    /** The frame that tells a client why its handshake failed: a status byte of 1 and the text. */
    fun rejectFrame(reason: String): ByteArray =
        frame(byteArrayOf(HANDSHAKE_REJECT.toByte()) + reason.toByteArray(Charsets.US_ASCII))

    /**
     * The server hello: the chosen protocol (1), the device name and the MAC address as text, each
     * ended by a zero byte. The MAC address is twelve lower-case hex digits, as ESPHome sends it.
     */
    fun serverHello(name: String, macAddress: String): ByteArray {
        val mac = macAddress.replace(":", "").lowercase()
        return byteArrayOf(1) + name.toByteArray(Charsets.US_ASCII) + byteArrayOf(0) +
            mac.toByteArray(Charsets.US_ASCII) + byteArrayOf(0)
    }

    /**
     * The prologue of the handshake: the text `NoiseAPIInit`, then the size of the client hello as
     * two bytes and the hello itself. The server hello is not part of it.
     */
    fun prologue(clientHello: ByteArray): ByteArray =
        PROLOGUE_INIT + byteArrayOf((clientHello.size ushr 8).toByte(), clientHello.size.toByte()) + clientHello
}

/**
 * Reads frames of an encrypted connection from a stream, blocking. The caller sets a socket read
 * timeout. A frame that is not valid is a [NoiseException] with the reject text ESPHome would send.
 */
class NoiseFrameReader(private val input: InputStream) {
    /**
     * The payload of the next frame, or null when the stream ended cleanly between two frames. A
     * frame over [maxPayload] bytes is refused with [oversizeReason] before its payload is read.
     */
    fun read(maxPayload: Int, oversizeReason: String?): ByteArray? {
        val first = input.read()
        if (first == -1) return null
        if (first != NoiseFrames.INDICATOR) throw NoiseException("Bad indicator byte", NoiseReject.BAD_INDICATOR)
        val high = input.read()
        val low = input.read()
        if (high == -1 || low == -1) throw NoiseException("Frame is cut short")
        val size = (high shl 8) or low
        if (size > maxPayload) throw NoiseException("Frame is too large", oversizeReason)
        val payload = ByteArray(size)
        var done = 0
        while (done < size) {
            val n = input.read(payload, done, size - done)
            if (n < 0) throw NoiseException("Frame is cut short")
            done += n
        }
        return payload
    }
}
