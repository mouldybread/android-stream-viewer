package com.tpn.streamviewer.security

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale

/**
 * The six-digit access code and the browser sessions. Only SHA-256 hashes of session tokens are
 * stored, at most [MAX_SESSIONS] of them; the oldest is dropped first.
 */
class AccessControl(
    private val store: SecretStore,
    private val random: SecureRandom = SecureRandom()
) {
    private val lock = Any()

    /** The current code. It is created the first time it is asked for. */
    fun currentCode(): String = synchronized(lock) {
        val existing = store.getString(KEY_CODE)
        if (existing != null && isWellFormed(existing)) {
            existing
        } else {
            val created = generateCode()
            store.putString(KEY_CODE, created)
            created
        }
    }

    /** Replaces the code with a different one and ends every session. */
    fun regenerateCode(): String = synchronized(lock) {
        val previous = store.getString(KEY_CODE)
        var created = generateCode()
        var tries = 0
        while (created == previous && tries < MAX_REGENERATE_TRIES) {
            created = generateCode()
            tries++
        }
        store.putString(KEY_CODE, created)
        store.remove(KEY_SESSIONS)
        created
    }

    /** Constant-time comparison. */
    fun checkCode(supplied: String?): Boolean {
        if (supplied == null) return false
        val expected = currentCode().toByteArray(Charsets.UTF_8)
        return MessageDigest.isEqual(expected, supplied.trim().toByteArray(Charsets.UTF_8))
    }

    /** Returns a new 256-bit token as 64 hex characters. Only its hash is stored. */
    fun createSession(): String = synchronized(lock) {
        val bytes = ByteArray(TOKEN_BYTES)
        random.nextBytes(bytes)
        val token = toHex(bytes)
        val hashes = loadHashes()
        hashes.add(hash(token))
        while (hashes.size > MAX_SESSIONS) {
            hashes.removeAt(0)
        }
        saveHashes(hashes)
        token
    }

    fun isValidSession(token: String?): Boolean {
        if (token.isNullOrEmpty()) return false
        val wanted = hash(token)
        return synchronized(lock) { loadHashes().contains(wanted) }
    }

    fun revokeSession(token: String?) {
        if (token.isNullOrEmpty()) return
        val wanted = hash(token)
        synchronized(lock) {
            val hashes = loadHashes()
            if (hashes.remove(wanted)) {
                saveHashes(hashes)
            }
        }
    }

    private fun loadHashes(): MutableList<String> {
        val raw = store.getString(KEY_SESSIONS) ?: return mutableListOf()
        return raw.split(",").filter { it.isNotEmpty() }.toMutableList()
    }

    private fun saveHashes(hashes: List<String>) {
        if (hashes.isEmpty()) {
            store.remove(KEY_SESSIONS)
        } else {
            store.putString(KEY_SESSIONS, hashes.joinToString(","))
        }
    }

    private fun generateCode(): String =
        String.format(Locale.ROOT, "%06d", random.nextInt(1_000_000))

    private fun isWellFormed(code: String): Boolean =
        code.length == CODE_LENGTH && code.all { it in '0'..'9' }

    private fun hash(token: String): String =
        toHex(MessageDigest.getInstance("SHA-256").digest(token.toByteArray(Charsets.UTF_8)))

    private fun toHex(bytes: ByteArray): String {
        val out = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            val v = b.toInt() and 0xff
            out.append(HEX[v ushr 4]).append(HEX[v and 0x0f])
        }
        return out.toString()
    }

    companion object {
        const val KEY_CODE = "access_code"
        const val KEY_SESSIONS = "session_hashes"
        const val CODE_LENGTH = 6
        const val MAX_SESSIONS = 20
        private const val MAX_REGENERATE_TRIES = 10
        private const val TOKEN_BYTES = 32
        private const val HEX = "0123456789abcdef"
    }
}
