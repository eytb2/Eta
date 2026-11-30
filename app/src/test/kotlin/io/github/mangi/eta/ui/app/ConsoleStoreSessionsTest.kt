package io.github.mangi.eta.ui.app

import io.github.mangi.eta.ui.state.ConsoleStore

import org.robolectric.RuntimeEnvironment
import io.github.mangi.eta.agent.terminal.TerminalEnvironment
import io.github.mangi.eta.agent.terminal.TerminalRuntime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ConsoleStoreSessionsTest {
    @Test fun newCreatesDistinctSessionsWhileEnvironmentSwitchReusesAnExistingSession() {
        val context = RuntimeEnvironment.getApplication()
        TerminalRuntime.initialize(context)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        val store = ConsoleStore(context, scope)
        try {
            store.open(TerminalEnvironment.ANDROID)
            val first = store.uiState.value.activeSessionId!!
            store.newSession()
            val second = store.uiState.value.activeSessionId!!
            assertNotEquals(first, second)
            assertEquals(2, store.uiState.value.sessions.size)
            store.switchSession(first)
            assertEquals(first, store.uiState.value.activeSessionId)
            store.open(TerminalEnvironment.ANDROID)
            assertEquals(2, store.uiState.value.sessions.size)
            assertEquals(first, store.uiState.value.activeSessionId)
            store.switchEnvironment(TerminalEnvironment.DEBIAN)
            assertEquals(TerminalEnvironment.DEBIAN, store.uiState.value.environment)
            assertEquals(2, store.uiState.value.sessions.size)
            store.switchEnvironment(TerminalEnvironment.ANDROID)
            assertEquals(first, store.uiState.value.activeSessionId)
            assertNull(store.uiState.value.failMessage)
            // No emulator has been attached: do not signal a real OS process in this JVM test.
            store.getSession(first)!!.javaClass.getDeclaredField("mShellPid").apply { isAccessible = true }.setInt(store.getSession(first), -1)
            store.closeSession(first)
            assertEquals(second, store.uiState.value.activeSessionId)
            assertEquals(1, store.uiState.value.sessions.size)
        } finally {
            store.uiState.value.sessions.toList().forEach { session ->
                val terminal = store.getSession(session.id)!!
                terminal.javaClass.getDeclaredField("mShellPid").apply { isAccessible = true }.setInt(terminal, -1)
                store.closeSession(session.id)
            }
            scope.cancel()
        }
    }
}
