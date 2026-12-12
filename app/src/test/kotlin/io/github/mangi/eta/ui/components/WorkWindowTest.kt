package io.github.mangi.eta.ui.components

import org.junit.Assert.*
import org.junit.Test
import io.github.mangi.eta.agent.tool.AgentPlanStep

class WorkWindowTest {
    @Test fun positionSurvivesRotationAndKeyboard() {
        val x = moveWindow(.2f, 30f, 100)
        assertEquals(50, workOffset(x, 100))
        assertEquals(250, workOffset(x, 500))
        assertEquals(0, workOffset(x, -1))
        assertEquals(x, moveWindow(x, 40f, 0))
        assertEquals(1f, moveWindow(x, 1000f, 10))
        assertEquals(0f, moveWindow(x, -1000f, 10))
    }

    @Test fun differentTasksMayRunWhileDuplicateActionsAreRejected() {
        try {
            assertTrue(WorkActions.acquire("a"))
            assertFalse(WorkActions.acquire("a"))
            assertTrue(WorkActions.acquire("b"))
            WorkActions.release("a")
            assertTrue(WorkActions.acquire("a"))
            assertFalse(WorkActions.acquire("b"))
        } finally {
            WorkActions.release("a")
            WorkActions.release("b")
        }
    }

    @Test fun progressCountsStepsOnly() {
        val plan = ChatPlan("Plan", listOf(AgentPlanStep("A", "completed"),
            AgentPlanStep("B", "in_progress"), AgentPlanStep("C", "pending")))
        assertEquals(1, plan.done)
        assertEquals(2, plan.remaining)
        assertEquals(0, ChatPlan().remaining)
    }
}
