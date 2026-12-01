package io.github.mangi.eta.agent.work

import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.subagent.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = android.app.Application::class)
class SubagentPersistenceTest {
    @get:Rule val temp = TemporaryFolder()
    @Test fun loadedContextPreservesPermissionsAndClosesUnknownCallsWithoutReexecution() {
        val disk = SubagentPersistence(temp.newFolder("contexts"))
        val profile = SubagentProfile("custom", "summary", "when", listOf("read"), "role", explicitTools = setOf("read_file"), disallowedTools = setOf("terminal"))
        val entry = SubagentSessionStore.Entry("sub_1", profile, history = listOf(
            AgentModelClient.ConversationMessage(role = "user", content = "task"),
            AgentModelClient.ConversationMessage(role = "assistant", toolCallsJson = "[{\"id\":\"pending\",\"type\":\"function\",\"function\":{\"name\":\"read_file\",\"arguments\":\"{}\"}}]"),
        ))
        disk.save("owner", listOf(entry))
        assertTrue(disk.load("other").isEmpty())
        val loaded = disk.load("owner").single()
        assertFalse(loaded.running.get())
        assertTrue(loaded.profile.isToolAllowed("read_file"))
        assertFalse(loaded.profile.isToolAllowed("terminal"))
        assertEquals("tool", loaded.history.last().role)
        assertTrue(loaded.history.last().content.contains("TOOL_INTERRUPTED"))
    }
}
