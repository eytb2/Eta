package io.github.mangi.eta.agent.terminal

import com.termux.terminal.TerminalEmulator
import com.termux.terminal.TerminalOutput
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [36])
class TermuxTerminalProtocolTest {
    private class Output : TerminalOutput() {
        val bytes = java.io.ByteArrayOutputStream()
        override fun write(data: ByteArray, offset: Int, count: Int) { bytes.write(data, offset, count) }
        override fun titleChanged(oldTitle: String?, newTitle: String?) {}
        override fun onCopyTextToClipboard(text: String?) {}
        override fun onPasteTextFromClipboard() {}
        override fun onBell() {}
        override fun onColorsChanged() {}
        fun text() = bytes.toString("UTF-8")
    }
    private fun TerminalEmulator.receive(text: String) {
        val bytes = text.toByteArray()
        append(bytes, bytes.size)
    }
    @Test fun pasteUsesTheModeRequestedByTheForegroundApplication() {
        val output = Output()
        val emulator = TerminalEmulator(output, 80, 4, 1, 1, 100, null)
        emulator.receive("\u001b[?2004h")
        emulator.paste("你好\r\nworld")
        assertEquals("\u001b[200~你好\rworld\u001b[201~", output.text())
        output.bytes.reset()
        emulator.receive("\u001b[?2004l")
        emulator.paste("a\nb")
        assertEquals("a\rb", output.text())
    }
    @Test fun shortcutArrowsFollowApplicationCursorMode() {
        val emulator = TerminalEmulator(Output(), 80, 4, 1, 1, 100, null)
        emulator.receive("\u001b[?1h")
        assertEquals("\u001bOA", TerminalKeyEncoder.key(TerminalKey.UP, applicationCursorKeys = emulator.isCursorKeysApplicationMode))
        emulator.receive("\u001b[?1l")
        assertEquals("\u001b[A", TerminalKeyEncoder.key(TerminalKey.UP, applicationCursorKeys = emulator.isCursorKeysApplicationMode))
    }
}
