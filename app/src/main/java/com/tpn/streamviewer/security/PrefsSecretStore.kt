package com.tpn.streamviewer.security

import android.content.Context
import androidx.core.content.edit

/** Keeps the access code and session hashes in their own preferences file (excluded from backup). */
class PrefsSecretStore(context: Context) : SecretStore {
    private val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    override fun getString(key: String): String? = prefs.getString(key, null)

    override fun putString(key: String, value: String) {
        prefs.edit(commit = true) { this.putString(key, value) }
    }

    override fun remove(key: String) {
        prefs.edit(commit = true) { this.remove(key) }
    }

    companion object {
        const val FILE = "remote_access"
    }
}
