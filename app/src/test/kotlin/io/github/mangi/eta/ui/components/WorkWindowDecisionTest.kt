package io.github.mangi.eta.ui.components

import io.github.mangi.eta.agent.work.WorkIndex
import io.github.mangi.eta.agent.work.WorkReview
import io.github.mangi.eta.agent.work.WorkStore
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = android.app.Application::class)
class WorkWindowDecisionTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun plansAreIndependentFromUserDecisions() {
        val store = WorkStore(temp.newFolder())
        val id = store.create("a", "Plan A", "run").getString("id")
        val task = store.update(id) {
            it.put("steps", JSONArray("""[{"step":"Read","status":"completed"},{"step":"Check","status":"pending"}]"""))
                .put("state", "review")
        }
        assertNull(workDecision(task))
        store.create("a", "Ordinary follow-up", "later")
        store.create("b", "Other conversation", "other")
        val plan = currentPlan(WorkIndex(store).scan().filter { it.item.optString("conversation") == "a" })
        assertEquals("Plan A", plan.title)
        assertEquals(1, plan.done)
        assertEquals(1, plan.remaining)
    }

    @Test fun onlyAnExplicitPendingRequestCanBeAuthorizedOnce() {
        val store = WorkStore(temp.newFolder())
        val id = store.create("chat", "task", "run").getString("id")
        val task = store.update(id) {
            it.put("state", "awaiting_approval").put("pending", JSONArray().put(JSONObject()
                .put("id", "one").put("tool", "example").put("arguments", JSONObject()).put("state", "pending")))
        }
        val request = checkNotNull(workDecision(task))
        assertEquals("one", request.requestId)
        WorkReview.approve(store, id, request.requestId, true, expectedPending = true)
        assertNull(workDecision(checkNotNull(store.get(id))))
        assertTrue(runCatching { WorkReview.approve(store, id, "one", false, expectedPending = true) }.isFailure)
    }

    @Test fun aRemoteReplyCannotAnswerAnotherRequest() {
        val store = WorkStore(temp.newFolder())
        val id = store.create("chat", "task", "run").getString("id")
        val task = store.update(id) {
            it.put("state", "awaiting_input").put("pending_mcp", JSONObject().put("operation_id", "current")
                .put("continuation", JSONObject("""{"required":[],"input_fields":{}}""")))
        }
        assertEquals("current", workDecision(task)?.requestId)
        assertTrue(runCatching { WorkReview.submitMcpInput(store, id, "{}", "previous") }.isFailure)
        WorkReview.submitMcpInput(store, id, "{}", "current")
        assertNull(workDecision(checkNotNull(store.get(id))))
    }
}
