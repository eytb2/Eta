package com.termux.terminal

import android.app.Application
import android.system.Os
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.Resetter

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class, shadows = [PendingTerminalSessionTest.RecordingOs::class])
class PendingTerminalSessionTest {
    @Implements(Os::class)
    class RecordingOs {
        companion object {
            val signals = mutableListOf<Int>()
            @Implementation @JvmStatic fun kill(pid: Int, signal: Int) { signals += pid }
            @Resetter @JvmStatic fun reset() { signals.clear() }
        }
    }
    @org.junit.Before fun clearSignals() { RecordingOs.signals.clear() }
    private fun session(): TerminalSession {
        val client = java.lang.reflect.Proxy.newProxyInstance(TerminalSessionClient::class.java.classLoader,
            arrayOf(TerminalSessionClient::class.java)) { _, _, _ -> null } as TerminalSessionClient
        return TerminalSession("/system/bin/sh", "/", arrayOf("/system/bin/sh"), emptyArray(), 1000, client)
    }
    @Test fun closingAnUnattachedTabNeverSignalsPidZeroOrStartsItLater() {
        val terminal = session()
        assertTrue(terminal.isRunning)
        terminal.finishIfRunning()
        assertTrue(RecordingOs.signals.isEmpty())
        assertFalse(terminal.isRunning)
        terminal.finishIfRunning()
        terminal.updateSize(80, 24, 10, 18)
        assertNull(terminal.emulator)
        assertTrue(RecordingOs.signals.isEmpty())
    }
    @Test fun closingAStartedSessionSignalsOnlyItsPositivePid() {
        val terminal = session()
        terminal.mShellPid = 12345
        terminal.finishIfRunning()
        assertEquals(listOf(12345), RecordingOs.signals)
        terminal.mShellPid = -1
        terminal.finishIfRunning()
        assertEquals(listOf(12345), RecordingOs.signals)
    }
}
