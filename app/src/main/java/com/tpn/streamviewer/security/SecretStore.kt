package com.tpn.streamviewer.security

/**
 * Where the access code and the session hashes are kept. The Android implementation uses its own
 * preferences file that is excluded from backup; tests use an in-memory map.
 */
interface SecretStore {
    fun getString(key: String): String?
    fun putString(key: String, value: String)
    fun remove(key: String)
}
