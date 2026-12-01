package io.github.mangi.eta.agent.runtime.ipc

import org.junit.Assert.assertEquals
import org.junit.Test

class AgentRuntimeWireMessageIdsTest {
    @Test
    fun messageIdsRemainUniqueAcrossCallAiAndChatProtocols() {
        val messages = AgentRuntimeWire::class.java.declaredFields
            .filter { it.name.startsWith("MSG_") && it.type == Int::class.javaPrimitiveType }
            .map { it.name to it.getInt(null) }
        assertEquals("Conflicting message IDs: $messages", messages.size, messages.map { it.second }.toSet().size)
    }
}
