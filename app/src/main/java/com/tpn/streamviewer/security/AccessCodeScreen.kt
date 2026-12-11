package com.tpn.streamviewer.security

enum class NewCodeResult { IGNORED, ARMED, REPLACED }

/**
 * The rules of the on-device access code screen, without any Android code so they can be tested.
 *
 * - On the first launch the screen opens by itself. It counts as seen once it has been closed,
 *   so a launch that was interrupted before the user read the code shows it again.
 * - After that it opens only when the user asks for it.
 * - "New code" needs two presses within [CONFIRM_WINDOW_MS]. The second one replaces the code
 *   and ends every browser session.
 * - The screen closes itself after [IDLE_TIMEOUT_MS] without a key press, so the code is not left
 *   on a TV that is on all day.
 * - Nothing here keeps the code once the screen is closed.
 */
class AccessCodeScreen(
    private val access: AccessControl,
    private val store: SecretStore,
    private val clock: () -> Long = { System.currentTimeMillis() }
) {
    var visible: Boolean = false
        private set

    var code: String = ""
        private set

    private var armedAt = NOT_ARMED
    private var lastActivityAt = 0L

    /** True until the screen has been opened and closed once. */
    fun needsFirstLaunchShow(): Boolean = store.getString(KEY_ACKNOWLEDGED) == null

    /** Opens the screen and returns the current code. */
    fun show(): String {
        code = access.currentCode()
        visible = true
        armedAt = NOT_ARMED
        lastActivityAt = clock()
        return code
    }

    fun hide() {
        if (!visible) return
        visible = false
        armedAt = NOT_ARMED
        code = ""
        store.putString(KEY_ACKNOWLEDGED, "1")
    }

    fun isArmed(): Boolean = armedAt != NOT_ARMED && clock() - armedAt <= CONFIRM_WINDOW_MS

    /** First press arms the button, a second press inside the window replaces the code. */
    fun pressNewCode(): NewCodeResult {
        if (!visible) return NewCodeResult.IGNORED
        lastActivityAt = clock()
        if (isArmed()) {
            code = access.regenerateCode()
            armedAt = NOT_ARMED
            return NewCodeResult.REPLACED
        }
        armedAt = clock()
        return NewCodeResult.ARMED
    }

    fun noteActivity() {
        if (visible) lastActivityAt = clock()
    }

    fun isIdleExpired(): Boolean = visible && clock() - lastActivityAt >= IDLE_TIMEOUT_MS

    companion object {
        const val KEY_ACKNOWLEDGED = "code_acknowledged"
        const val CONFIRM_WINDOW_MS = 5_000L
        const val IDLE_TIMEOUT_MS = 120_000L
        private const val NOT_ARMED = -1L
    }
}
