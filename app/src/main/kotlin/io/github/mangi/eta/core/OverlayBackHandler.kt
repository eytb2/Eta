package io.github.mangi.eta.core

import android.os.Build
import android.view.KeyEvent
import android.view.View
import java.io.Closeable

/** A focusable overlay uses key events before API 33 and the system dispatcher afterwards. */
internal object OverlayBackHandler {
    fun register(view: View, onBack: () -> Unit): Closeable {
        if (Build.VERSION.SDK_INT >= 33) return Api33.register(view, onBack)
        var pressed = false
        fun handle(key: Int, event: KeyEvent): Boolean =
            if (key != KeyEvent.KEYCODE_BACK) false else when (event.action) {
                KeyEvent.ACTION_DOWN -> { if (event.repeatCount == 0) pressed = true; true }
                KeyEvent.ACTION_UP -> {
                    val invoke = pressed && !event.isCanceled
                    pressed = false
                    if (invoke) onBack()
                    true
                }
                else -> false
            }
        view.setOnKeyListener { _, key, event -> handle(key, event) }
        // Compose's child view may own focus. Unhandled keys bubble back to the overlay root.
        val unhandled = View.OnUnhandledKeyEventListener { _, event -> handle(event.keyCode, event) }
        view.addOnUnhandledKeyEventListener(unhandled)
        return Closeable {
            pressed = false
            view.setOnKeyListener(null)
            view.removeOnUnhandledKeyEventListener(unhandled)
        }
    }

    @androidx.annotation.RequiresApi(33)
    private object Api33 {
        fun register(view: View, onBack: () -> Unit): Closeable {
            val dispatcher = view.findOnBackInvokedDispatcher() ?: return Closeable { }
            val callback = android.window.OnBackInvokedCallback { onBack() }
            dispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_OVERLAY, callback)
            var registered = true
            return Closeable {
                if (registered) { registered = false; dispatcher.unregisterOnBackInvokedCallback(callback) }
            }
        }
    }
}
