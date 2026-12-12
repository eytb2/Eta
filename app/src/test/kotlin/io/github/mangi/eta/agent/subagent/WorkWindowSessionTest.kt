package io.github.mangi.eta.agent.subagent

import io.github.mangi.eta.agent.runtime.AgentRunController
import org.junit.Assert.*
import org.junit.Test

class WorkWindowSessionTest {
    @Test fun stopTargetsOnlyTheDisplayedInstance() {
        val store = SubagentSessionStore
        fun create(scope: String) = (store.createNew(
            context = null, sessionScopeKey = scope, conversationId = null, parentRunId = scope,
            parentToolCallId = "same-call", requestedName = "same-name", description = "", prompt = "",
            readonly = true, forked = false, initialHistory = emptyList(), controller = AgentRunController(),
        ) as SubagentSessionStore.CreateOutcome.Created).handle
        val first = create("window-first")
        val other = create("window-other")
        try {
            assertTrue(store.activeSessions().any { it.handle === first })
            assertTrue(store.stopSession(first))
            assertTrue(first.controller.isCancelled)
            assertFalse(other.controller.isCancelled)
            assertFalse(store.stopSession(first))
            store.releaseActive(first.sessionScopeKey, first.subagentId)
            assertFalse(store.stopSession(first))
        } finally {
            store.clearConversation(first.sessionScopeKey)
            store.clearConversation(other.sessionScopeKey)
        }
    }
}
