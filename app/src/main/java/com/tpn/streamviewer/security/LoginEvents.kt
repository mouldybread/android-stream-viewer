package com.tpn.streamviewer.security

/**
 * Tells the screen that someone signed in with the access code, so the on-device code panel can
 * close itself. The login route runs on a server thread and the panel lives in the Activity, so
 * they meet here without holding each other. The listener is set while a panel exists and is
 * called from the server thread: it must hand the work to the main thread.
 */
object LoginEvents {
    @Volatile
    var onSuccess: (() -> Unit)? = null

    fun loginSucceeded() {
        try {
            onSuccess?.invoke()
        } catch (e: Exception) {
            // A listener that fails must never turn a good sign-in into an error.
        }
    }
}
