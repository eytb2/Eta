package io.github.mangi.eta.agent.work

import io.github.mangi.eta.agent.model.provider.AgentModelClient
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
class WorkInteractionTest {
    @get:Rule val temp = TemporaryFolder()
    private fun contract(): JSONObject = McpContinuation.contract(JSONObject("""{
      "continuation":{"tool":"resume","arguments":{"ticket":"fixed"},
      "inputSchema":{"type":"object","properties":{"answer":{"type":"string","enum":["yes","no"]}},"required":["answer"]}}
    }""")) { if (it == "resume") "mcp_resume" else null }!!
    @Test fun continuationCannotChangeFixedArgumentsOrInventAnEndpoint() {
        val c = contract(); val input = JSONObject("""{"answer":"yes"}""")
        assertTrue(McpContinuation.accepts(c, input, "mcp_resume", JSONObject("""{"answer":"yes","ticket":"fixed"}""")))
        assertFalse(McpContinuation.accepts(c, input, "mcp_resume", JSONObject("""{"answer":"no","ticket":"fixed"}""")))
        assertFalse(McpContinuation.accepts(c, input, "mcp_resume", JSONObject("""{"answer":"yes","ticket":"changed"}""")))
        assertFalse(McpContinuation.accepts(c, input, "other_server", JSONObject("""{"answer":"yes","ticket":"fixed"}""")))
        assertNull(McpContinuation.contract(JSONObject()) { "mcp_resume" })
        assertFalse(McpContinuation.accepts(c, JSONObject(), "mcp_resume", JSONObject("""{"ticket":"fixed"}""")))
    }
    @Test fun remoteInputWaitsForUserAndNeverReplaysTheOriginalCall() {
        val store = WorkStore(temp.newFolder("wait"))
        var starts = 0; var resumes = 0
        val raw = AgentModelClient.ToolExecutor { call ->
            if (call.name == "mcp_start") {
                starts++
                AgentModelClient.ToolResult(JSONObject().put("ok", false).put("code", "MCP_INPUT_REQUIRED")
                    .put("status", "awaiting_user").put("continuation", contract()).toString(), sensitive = true)
            } else {
                resumes++
                AgentModelClient.ToolResult("""{"ok":true}""", sensitive = true)
            }
        }
        val work = WorkSession(store, "chat", "run", "remote action").also { it.attach(raw) }
        val executor = work.wrap(raw)
        fun invoke(name: String, args: String = "{}") = JSONObject(executor.execute(AgentModelClient.ToolCall("$name-$starts-$resumes", name, args)).content)
        assertEquals("MCP_INPUT_REQUIRED", invoke("mcp_start").getString("code"))
        assertEquals("awaiting_input", work.record().getString("state"))
        assertFalse(invoke("mcp_start").getBoolean("ok"))
        assertFalse(invoke("mcp_resume", """{"ticket":"fixed","answer":"yes"}""").getBoolean("ok"))
        assertEquals(1, starts); assertEquals(0, resumes)
        WorkReview.submitMcpInput(store, work.taskId, """{"answer":"yes"}""")
        assertFalse(invoke("mcp_resume", """{"ticket":"other","answer":"yes"}""").getBoolean("ok"))
        assertTrue(invoke("mcp_resume", """{"ticket":"fixed","answer":"yes"}""").getBoolean("ok"))
        assertEquals(1, resumes)
        assertFalse(work.record().has("pending_mcp"))
        assertEquals("completed", work.record().getJSONArray("operations").getJSONObject(0).getString("state"))
    }
    @Test fun projectHistoryRequiresPerConversationGrantAndRevocationIsImmediate() {
        val project = temp.newFolder("p").path
        val store = WorkStore(temp.newFolder("history"))
        store.configure(JSONObject().put("project_root", project).put("project_environment", "android").put("project_history", true))
        var reads = 0
        val work = WorkSession(store, "current", "run", "history", readHistory = { owner, _ ->
            reads++; AgentModelClient.ToolResult(JSONObject().put("ok", true).put("owner", owner).toString())
        })
        val raw = AgentModelClient.ToolExecutor { error("No other tool should run") }
        work.attach(raw)
        val executor = work.wrap(raw)
        fun read(owner: String) = JSONObject(executor.execute(AgentModelClient.ToolCall("read-$owner", "project_history",
            JSONObject().put("action", "read").put("conversation_id", owner).toString())).content)
        assertFalse(read("secret").getBoolean("ok")); assertEquals(0, reads)
        val selected = store.create("allowed", "goal", "old").put("project_root", project).put("project_environment", "android")
        store.put(selected.getString("id"), selected)
        WorkReview.grantHistory(store, selected, true)
        assertTrue(read("allowed").getBoolean("ok")); assertEquals(1, reads)
        assertFalse(read("secret").getBoolean("ok")); assertEquals(1, reads)
        WorkReview.grantHistory(store, selected, false)
        assertFalse(read("allowed").getBoolean("ok")); assertEquals(1, reads)
    }
    @Test fun scheduledGoalsRemainProposalsUntilAUserEnablesThem() {
        val store = WorkStore(temp.newFolder("schedule"))
        val work = WorkSession(store, "chat", "run", "automation")
        val executor = work.wrap(AgentModelClient.ToolExecutor { error("Proposal must not execute any external tool") })
        val result = JSONObject(executor.execute(AgentModelClient.ToolCall("proposal", "task_schedule", JSONObject()
            .put("action", "propose").put("goal", "summarize").put("due_at", System.currentTimeMillis() + 600_000).toString())).content)
        assertTrue(result.getBoolean("ok"))
        val saved = store.get("automations")!!.getJSONArray("items").getJSONObject(0)
        assertEquals("proposed", saved.getString("state"))
        assertFalse(saved.has("model_id"))
    }
}
