package io.github.mangi.eta.agent.work

import io.github.mangi.eta.agent.model.provider.AgentModelClient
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
class WorkDiagnosticsTest {
    @get:Rule val temp = TemporaryFolder()
    private fun store() = WorkStore(temp.newFolder())
    private fun call(id: String = "call", tool: String = "terminal", args: JSONObject = JSONObject()) =
        AgentModelClient.ToolCall(id, tool, args.toString())
    private fun result(json: JSONObject) = AgentModelClient.ToolResult(json.toString())

    @Test fun failedCommandRecordsEnvironmentAndExitWithoutArgumentsOrOutput() {
        val store = store()
        val work = WorkSession(store, "chat", "run-secret", "goal-secret")
        val output = result(JSONObject().put("ok", false).put("exit_code", 127).put("stderr", "output-secret"))
        val executor = work.wrap(AgentModelClient.ToolExecutor { output })
        val actual = JSONObject(executor.execute(call(args = JSONObject().put("environment", "android").put("command", "command-secret"))).content)
        assertEquals(127, actual.getInt("exit_code"))
        assertFalse(actual.getBoolean("ok"))
        val task = work.record()
        val summary = WorkDiagnostics.summarize(task)
        assertEquals(1, summary.failures)
        assertEquals(WorkDiagnostics.Kind.ENVIRONMENT, summary.recent.single().kind)
        assertEquals("android", summary.recent.single().environment)
        assertEquals(127, summary.recent.single().exitCode)
        assertTrue(task.getJSONArray("evidence").getJSONObject(0).getBoolean("diagnostic_recorded"))
        val stored = task.getJSONArray("diagnostics").toString() + WorkDiagnostics.report(task)
        for (secret in listOf("run-secret", "goal-secret", "command-secret", "output-secret")) assertFalse(secret, secret in stored)
    }
    @Test fun preExecutionApprovalFailureIsDiagnosedWithoutExecutingCommand() {
        val store = store()
        store.configure(JSONObject().put("restricted", true))
        val work = WorkSession(store, "chat", "run", "goal")
        var calls = 0
        val executor = work.wrap(AgentModelClient.ToolExecutor { calls++; error("Must not execute") })
        val output = JSONObject(executor.execute(call(args = JSONObject().put("command", "touch /tmp/not-run"))).content)
        assertEquals("APPROVAL_REQUIRED", output.getString("code"))
        assertEquals(0, calls)
        val summary = WorkDiagnostics.summarize(work.record())
        assertEquals(1, summary.counts[WorkDiagnostics.Kind.PERMISSION])
        assertEquals(1, summary.approvals)
        assertTrue(WorkDiagnostics.needsAttention(work.record(), summary))
    }
    @Test fun unknownSideEffectsRemainUnknownAfterDiagnosticReads() {
        val store = store()
        val work = WorkSession(store, "chat", "run", "goal")
        store.update(work.taskId) { it.put("operations", JSONArray().put(JSONObject().put("id", "op").put("state", "unknown"))) }
        val output = work.wrap(AgentModelClient.ToolExecutor { error("Must not execute") }).execute(call())
        assertEquals("TOOL_OUTCOME_UNKNOWN", JSONObject(output.content).getString("code"))
        val task = work.record()
        val before = task.toString()
        assertEquals(1, WorkDiagnostics.summarize(task).unknown)
        assertTrue(WorkDiagnostics.report(task).contains("待核实"))
        assertEquals(before, task.toString())
        assertEquals("unknown", work.record().getJSONArray("operations").getJSONObject(0).getString("state"))
    }
    @Test fun legacyEvidenceAndRunErrorsAreReadWithoutMigrationOrSecrets() {
        val task = JSONObject().put("id", "task-legacy").put("state", "blocked")
            .put("last_error", "HTTP 401 provider-secret")
            .put("evidence", JSONArray().put(JSONObject().put("ok", false).put("tool", "read_file").put("code", "FILE_TIMEOUT"))
                .put(JSONObject().put("ok", false).put("tool", "update_plan").put("code", "STEP_EVIDENCE_REQUIRED")))
        val summary = WorkDiagnostics.summarize(task)
        assertEquals(2, summary.failures)
        assertEquals(WorkDiagnostics.Kind.MODEL, summary.runFailure)
        assertEquals(1, summary.counts[WorkDiagnostics.Kind.TIMEOUT])
        assertTrue(WorkDiagnostics.needsAttention(task, summary))
        assertFalse(WorkDiagnostics.report(task).contains("provider-secret"))
        task.put("state", "completed")
        assertFalse(WorkDiagnostics.needsAttention(task, summary))
        assertEquals(2, WorkDiagnostics.summarize(task).failures)
    }
    @Test fun boundedDetailsRetainCumulativeCountsAcrossStoreRecreation() {
        val store = store()
        val work = WorkSession(store, "chat", "run", "goal")
        val executor = work.wrap(AgentModelClient.ToolExecutor { result(JSONObject().put("ok", false).put("code", "FILE_TIMEOUT")) })
        repeat(WorkDiagnostics.RETAINED_FAILURES + 3) { executor.execute(call(id = "failure-$it", tool = "read_file", args = JSONObject().put("path", "/file-$it"))) }
        val persisted = WorkStore(store.directory).get(work.taskId)!!
        assertEquals(WorkDiagnostics.RETAINED_FAILURES, persisted.getJSONArray("diagnostics").length())
        assertEquals(WorkDiagnostics.RETAINED_FAILURES + 3, WorkDiagnostics.summarize(persisted).failures)
    }
    @Test fun reusedProviderCallIdsAreCountedAsSeparateFailuresWithoutLegacyDuplication() {
        val work = WorkSession(store(), "chat", "run", "goal")
        val executor = work.wrap(AgentModelClient.ToolExecutor { result(JSONObject().put("ok", false).put("code", "SCRIPT_FAILED")) })
        repeat(2) { executor.execute(call(id = "same-provider-id", tool = "browser_use")) }
        assertEquals(2, work.record().getJSONArray("evidence").length())
        assertEquals(2, WorkDiagnostics.summarize(work.record()).failures)
    }
    @Test fun exceptionsPreserveOriginalFailureAndOnlyRecordClassification() {
        val work = WorkSession(store(), "chat", "run", "goal")
        val failure = IllegalStateException("TASK_NO_PROGRESS: private-detail")
        try {
            work.wrap(AgentModelClient.ToolExecutor { throw failure }).execute(call())
            fail("Expected original exception")
        } catch (actual: IllegalStateException) { assertSame(failure, actual) }
        assertEquals(1, WorkDiagnostics.summarize(work.record()).counts[WorkDiagnostics.Kind.PROGRESS])
        assertFalse(work.record().getJSONArray("diagnostics").toString().contains("private-detail"))
    }
    @Test fun successfulToolsDoNotAcquireFailureRecordsOrLoseSensitiveFlag() {
        val work = WorkSession(store(), "chat", "run", "goal")
        val output = AgentModelClient.ToolResult("{\"ok\":true}", sensitive = true)
        val actual = work.wrap(AgentModelClient.ToolExecutor { output }).execute(call(tool = "mcp_private"))
        assertTrue(actual.sensitive)
        assertEquals(0, WorkDiagnostics.summarize(work.record()).failures)
        assertFalse(work.record().has("diagnostics"))
    }
    @Test fun taskControlExposesClassifiedRecoveryWithoutRawDiagnosticPayload() {
        val work = WorkSession(store(), "chat", "run", "goal")
        val executor = work.wrap(AgentModelClient.ToolExecutor { result(JSONObject().put("ok", false).put("code", "STEP_EVIDENCE_REQUIRED")) })
        executor.execute(call(tool = "update_plan", args = JSONObject().put("plan", JSONArray().put(
            JSONObject().put("step", "verify").put("status", "completed")))))
        val output = JSONObject(executor.execute(call(id = "diagnose", tool = "task_control", args = JSONObject().put("action", "get"))).content)
        assertEquals(1, output.getJSONObject("diagnosis").getInt("failed_tools"))
        assertTrue(output.getJSONObject("diagnosis").toString().contains("evidence_id"))
    }
    @Test fun structuredModelFailuresRemainClassifiedWithoutRelyingOnLocalizedMessages() {
        val work = WorkSession(store(), "chat", "run", "goal")
        work.finish(false, "localized-provider-secret", "MODEL_TIMEOUT")
        val task = work.record()
        assertEquals("MODEL_TIMEOUT", task.getString("last_error_code"))
        assertEquals(WorkDiagnostics.Kind.MODEL, WorkDiagnostics.summarize(task).runFailure)
        assertFalse(WorkDiagnostics.report(task).contains("localized-provider-secret"))
        work.finish(true, "done")
        assertNull(WorkDiagnostics.summarize(work.record()).runFailure)
        assertEquals("", WorkDiagnostics.runCode("custom-provider-secret", "unclassified-secret"))
    }
    @Test fun sensitiveMcpErrorsNeverPersistMessageOrCustomCode() {
        val work = WorkSession(store(), "chat", "run", "goal-secret")
        val output = AgentModelClient.ToolResult(JSONObject().put("ok", false).put("code", "provider-secret")
            .put("message", "bearer-secret").toString(), sensitive = true)
        work.wrap(AgentModelClient.ToolExecutor { output }).execute(call(tool = "mcp_account_private", args = JSONObject().put("token", "argument-secret")))
        val summary = WorkDiagnostics.summarize(work.record())
        assertEquals("MCP工具", summary.recent.single().tool)
        val exported = WorkDiagnostics.report(work.record())
        for (secret in listOf("goal-secret", "provider-secret", "bearer-secret", "argument-secret", "account_private")) assertFalse(secret, secret in exported)
    }
}
