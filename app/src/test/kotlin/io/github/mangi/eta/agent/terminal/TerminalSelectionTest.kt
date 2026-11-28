package io.github.mangi.eta.agent.terminal

import android.app.Activity
import com.termux.terminal.TerminalEmulator
import com.termux.terminal.TerminalOutput
import com.termux.view.TerminalView
import com.termux.view.TerminalViewClient
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TerminalSelectionTest {
    @Test fun selectAllIncludesScrollbackAndCanBeDismissedImmediately() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val view = TerminalView(activity, null)
        view.setTerminalViewClient(java.lang.reflect.Proxy.newProxyInstance(
            TerminalViewClient::class.java.classLoader, arrayOf(TerminalViewClient::class.java),
        ) { _, method, _ -> when (method.returnType) {
            java.lang.Boolean.TYPE -> false
            java.lang.Float.TYPE -> 1f
            else -> null
        } } as TerminalViewClient)
        view.isFocusableInTouchMode = true
        view.setTextSize(24)
        activity.setContentView(view)
        val output = object : TerminalOutput() {
            override fun write(data: ByteArray, offset: Int, count: Int) {}
            override fun titleChanged(oldTitle: String?, newTitle: String?) {}
            override fun onCopyTextToClipboard(text: String?) {}
            override fun onPasteTextFromClipboard() {}
            override fun onBell() {}
            override fun onColorsChanged() {}
        }
        val emulator = TerminalEmulator(output, 40, 3, 1, 1, 100, null)
        val text = "历史第一行\r\nsecond\r\nthird\r\nlast".toByteArray()
        emulator.append(text, text.size)
        view.mEmulator = emulator
        view.selectAllText()
        assertTrue(view.isSelectingText)
        assertTrue(view.selectedText.contains("历史第一行"))
        assertTrue(view.selectedText.contains("last"))
        view.stopTextSelectionMode()
        assertFalse(view.isSelectingText)
        activity.finish()
    }
}
