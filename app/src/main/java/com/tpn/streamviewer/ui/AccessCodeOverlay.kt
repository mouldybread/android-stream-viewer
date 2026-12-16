package com.tpn.streamviewer.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.tpn.streamviewer.net.LocalAddress
import com.tpn.streamviewer.security.AccessCodeScreen
import com.tpn.streamviewer.security.LoginEvents
import com.tpn.streamviewer.security.NewCodeResult

/**
 * Full-screen panel that shows the access code. It opens by itself on the first launch and
 * afterwards on a long press of the remote's select button. Back closes it, and so does a
 * successful sign-in with the code (see [LoginEvents]), so the code is not left on the screen once
 * it has been used. The rules live in [AccessCodeScreen]; this class only draws them and reads
 * the remote.
 */
@SuppressLint("SetTextI18n")
class AccessCodeOverlay(
    private val activity: Activity,
    private val screen: AccessCodeScreen,
    private val portProvider: () -> Int
) {
    private val handler = Handler(Looper.getMainLooper())
    private val root = FrameLayout(activity)
    private val codeView = text(72f, Color.WHITE, bold = true)
    private val addressView = text(20f, LIGHT_GRAY)
    private val newCodeButton = Button(activity)
    private var longPressPending = false
    private var swallowUntilUp = false

    private val longPressRunnable = Runnable {
        longPressPending = false
        swallowUntilUp = true
        show()
    }

    private val idleRunnable = object : Runnable {
        override fun run() {
            if (!screen.visible) return
            if (screen.isIdleExpired()) {
                hide()
            } else {
                handler.postDelayed(this, IDLE_CHECK_MS)
            }
        }
    }

    private val disarmRunnable = Runnable { refreshButton() }

    init {
        val title = text(28f, Color.WHITE, bold = true)
        title.text = "Remote access code"
        codeView.typeface = Typeface.MONOSPACE
        codeView.letterSpacing = 0.15f
        val hint = text(16f, LIGHT_GRAY)
        hint.text = "Press Back to close"

        newCodeButton.isFocusable = true
        newCodeButton.isFocusableInTouchMode = true
        newCodeButton.textSize = 20f
        newCodeButton.setOnClickListener { onNewCodePressed() }

        val column = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(48), dp(32), dp(48), dp(32))
        }
        column.addView(title, spaced(0))
        column.addView(codeView, spaced(24))
        column.addView(addressView, spaced(24))
        column.addView(newCodeButton, spaced(32))
        column.addView(hint, spaced(24))

        root.setBackgroundColor(OVERLAY_BACKGROUND)
        root.isClickable = true
        root.isFocusable = true
        root.visibility = View.GONE
        root.addView(
            column,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        )

        val content = activity.findViewById<ViewGroup>(android.R.id.content)
        content.addView(
            root,
            ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )

        // The sign-in runs on a server thread; closing the panel must happen on the main one.
        LoginEvents.onSuccess = {
            handler.post { if (screen.visible) hide() }
        }
    }

    val isVisible: Boolean
        get() = screen.visible

    /** Called once the server is up. Opens the screen only if the user has never seen it. */
    fun showIfFirstLaunch() {
        if (screen.needsFirstLaunchShow() && !screen.visible) show()
    }

    fun show() {
        codeView.text = screen.show()
        addressView.text = "Open http://${LocalAddress.get(activity)}:${portProvider()} in a browser and enter this code.\n" +
            "Scripts and Home Assistant send it in the X-Access-Code header."
        refreshButton()
        root.visibility = View.VISIBLE
        root.bringToFront()
        newCodeButton.requestFocus()
        handler.removeCallbacks(idleRunnable)
        handler.postDelayed(idleRunnable, IDLE_CHECK_MS)
    }

    fun hide() {
        handler.removeCallbacks(idleRunnable)
        handler.removeCallbacks(disarmRunnable)
        screen.hide()
        codeView.text = ""
        root.visibility = View.GONE
    }

    fun release() {
        LoginEvents.onSuccess = null
        handler.removeCallbacksAndMessages(null)
        codeView.text = ""
    }

    /**
     * Looks at every key press before the page does. Returns true when the key was used here.
     * A short press of select is not touched, so the page behaves as before.
     */
    fun onKey(event: KeyEvent): Boolean {
        if (swallowUntilUp && event.keyCode in SELECT_KEYS) {
            if (event.action == KeyEvent.ACTION_UP) swallowUntilUp = false
            return true
        }
        if (screen.visible) {
            screen.noteActivity()
            if (event.keyCode == KeyEvent.KEYCODE_BACK) {
                if (event.action == KeyEvent.ACTION_UP) hide()
                return true
            }
            return false
        }
        if (event.keyCode in SELECT_KEYS) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                if (event.repeatCount == 0 && !longPressPending) {
                    longPressPending = true
                    handler.postDelayed(longPressRunnable, LONG_PRESS_MS)
                }
            } else if (event.action == KeyEvent.ACTION_UP) {
                handler.removeCallbacks(longPressRunnable)
                longPressPending = false
            }
        }
        return false
    }

    private fun onNewCodePressed() {
        when (screen.pressNewCode()) {
            NewCodeResult.ARMED -> {
                refreshButton()
                handler.removeCallbacks(disarmRunnable)
                handler.postDelayed(disarmRunnable, AccessCodeScreen.CONFIRM_WINDOW_MS + 200)
            }
            NewCodeResult.REPLACED -> {
                handler.removeCallbacks(disarmRunnable)
                codeView.text = screen.code
                refreshButton()
            }
            NewCodeResult.IGNORED -> Unit
        }
    }

    private fun refreshButton() {
        newCodeButton.text = if (screen.isArmed()) {
            "Press again to replace the code and sign out every browser"
        } else {
            "New code"
        }
    }

    private fun text(size: Float, color: Int, bold: Boolean = false): TextView = TextView(activity).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
        setTextColor(color)
        gravity = Gravity.CENTER
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun spaced(topDp: Int): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = dp(topDp)
            gravity = Gravity.CENTER_HORIZONTAL
        }

    private fun dp(value: Int): Int = (value * activity.resources.displayMetrics.density).toInt()

    companion object {
        private const val LONG_PRESS_MS = 800L
        private const val IDLE_CHECK_MS = 5_000L
        private val OVERLAY_BACKGROUND = Color.argb(0xF0, 0, 0, 0)
        private val LIGHT_GRAY = Color.rgb(0xBB, 0xBB, 0xBB)
        private val SELECT_KEYS = setOf(
            KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_NUMPAD_ENTER,
            KeyEvent.KEYCODE_BUTTON_A
        )
    }
}
