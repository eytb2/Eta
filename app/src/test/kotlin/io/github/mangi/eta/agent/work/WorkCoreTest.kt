package io.github.mangi.eta.agent.work

import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.runtime.ipc.AgentEvent
import io.github.mangi.eta.agent.runtime.AgentTokenUsage
import io.github.mangi.eta.agent.terminal.*
import io.github.mangi.eta.agent.terminal.files.FileToolDispatcher
import io.github.mangi.eta.agent.terminal.files.LocalFileToolBackend
import io.github.mangi.eta.agent.tool.AgentPlanTool
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files
import java.util.concurrent.Executors

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = android.app.Application::class)
class WorkCoreTest {
    @get:Rule val temp = TemporaryFolder()
    private fun fails(block: () -> Unit) {
        var caught = false
        try { block() } catch (_: Exception) { caught = true }
        assertTrue("Expected rejection", caught)
    }
    @Test fun durableRecordsAndAtomicUpdatesSurviveStoreRecreation() {
        val dir = temp.newFolder("store")
        val store = WorkStore(dir)
        val task = store.create("chat", "goal", "run")
        val id = task.getString("id")
        val pool = Executors.newFixedThreadPool(4)
        try {
            val jobs = (0 until 4).map { pool.submit { repeat(10) { WorkStore(dir).update(id) { it.put("count", it.optInt("count") + 1) } } } }
            jobs.forEach { it.get() }
        } finally { pool.shutdownNow() }
        assertEquals(40, WorkStore(dir).get(id)!!.getInt("count"))
        val digest = store.blob(id, "原文\n")
        assertEquals("原文\n", WorkStore(dir).content(id, digest))
        fails { store.get("../../other") }
        fails { store.erase(id) }
    }
    @Test fun projectRulesUseNestedOverridesAndRespectByteBudget() {
        val files = mapOf("/p/AGENTS.md" to "root", "/p/sub/AGENTS.md" to "ignored",
            "/p/sub/AGENTS.override.md" to "child", "/p/sub/deeper/AGENTS.md" to "中".repeat(1000))
        val result = ProjectInstructions.load("/p", "/p/sub/deeper", files::get, 700)
        assertTrue(result.text.indexOf("root") < result.text.indexOf("child"))
        assertFalse(result.text.contains("ignored"))
        assertTrue(result.truncated)
        assertTrue(result.text.toByteArray().size <= 700)
        fails { ProjectInstructions.load("/p", "/p-other", files::get) }
        fails { ProjectInstructions.load("/", "/p", files::get) }
    }
    @Test fun canonicalFileBoundaryRejectsSymlinksAndSiblingPrefixes() {
        val project = temp.newFolder("project")
        val outside = temp.newFile("outside").apply { writeText("private") }
        val backend = ProjectFileBackend(LocalFileToolBackend(project), project.path)
        Files.createSymbolicLink(File(project, "escape").toPath(), outside.toPath())
        fails { backend.readBytes(File(project, "escape").path, 0, 100) }
        fails { backend.write(File(project, "../outside").path, "bad".toByteArray(), false) }
        assertEquals("private", outside.readText())
        val target = File(project, "new")
        backend.write(target.path, "first".toByteArray(), false, "missing")
        fails { backend.write(target.path, "second".toByteArray(), false, "missing") }
        assertEquals("first", target.readText())
        val controls = File(project, "control").apply { mkdirs() }
        val policy = File(controls, "settings.json").apply { writeText("user policy") }
        val confined = ProjectFileBackend(LocalFileToolBackend(project), project.path, listOf(controls.path))
        fails { confined.write(policy.path, "model policy".toByteArray(), false) }
        assertEquals("user policy", policy.readText())
    }
    @Test fun budgetsShareReportedUsageAndLatchAfterExhaustion() {
        val budget = WorkBudget(JSONObject().put("max_tokens", 15).put("repeat_limit", 0))
        budget.event("parent", AgentEvent.UsageReceived(1, AgentTokenUsage(inputTokens = 4, outputTokens = 1)))
        budget.event("parent", AgentEvent.UsageReceived(1, AgentTokenUsage(inputTokens = 4, outputTokens = 1)))
        budget.event("child", AgentEvent.UsageReceived(1, AgentTokenUsage(inputTokens = 6, outputTokens = 4)))
        assertEquals(15, budget.snapshot().getInt("reported_tokens"))
        fails { budget.check() }
        val repeated = WorkBudget(JSONObject().put("repeat_limit", 2))
        repeated.tool("read_file", "{}", "same")
        fails { repeated.tool("read_file", "{}", "same") }
        fails { repeated.check() }
        val rounds = WorkBudget(JSONObject().put("max_rounds", 1))
        rounds.round(); fails { rounds.round() }; fails { rounds.check() }
        var time = 0L
        val timed = WorkBudget(JSONObject().put("max_seconds", 2)) { time }
        timed.check(); time = 2_000_000_000L; fails { timed.check() }
    }
    @Test fun activeJobWaitsDoNotTripNoProgressButFastPollingStillDoes() {
        val args = JSONObject().put("action", "wait").put("job_id", "job-1").put("wait_ms", 1000)
        val result = JSONObject().put("ok", true).put("job_id", "job-1")
            .put("running", true).put("wait_timed_out", true)
        val waiting = WorkBudget(JSONObject().put("repeat_limit", 2))
        repeat(6) { waiting.tool("terminal_job", args.toString(), result.toString()) }
        waiting.check()
        val polling = WorkBudget(JSONObject().put("repeat_limit", 2))
        args.put("wait_ms", 0)
        polling.tool("terminal_job", args.toString(), result.toString())
        fails { polling.tool("terminal_job", args.toString(), result.toString()) }
        val completed = WorkBudget(JSONObject().put("repeat_limit", 2))
        args.put("wait_ms", 1000); result.put("running", false).put("wait_timed_out", false)
        completed.tool("terminal_job", args.toString(), result.toString())
        fails { completed.tool("terminal_job", args.toString(), result.toString()) }
    }
    @Test fun readOnlySearchTimeoutDoesNotBlockNextOperation() {
        val work = WorkSession(WorkStore(temp.newFolder()), "chat", "run", "inspect")
        val cmd = """echo "## 找手顺文件"; find /workspace /data/local/tmp/eta -iname "*2FA*" -o -iname "*手顺*" 2>/dev/null | head -20; echo "## 全盘搜"; find / -iname "*2FA*手顺*" 2>/dev/null | head -10"""
        val executor = work.wrap(AgentModelClient.ToolExecutor { call ->
            AgentModelClient.ToolResult(if (call.id == "find") """{"ok":false,"timed_out":true}""" else """{"ok":true}""")
        })
        executor.execute(AgentModelClient.ToolCall("find", "terminal", JSONObject().put("command", cmd).toString()))
        assertEquals("failed", work.record().getJSONArray("operations").getJSONObject(0).getString("state"))
        val next = executor.execute(AgentModelClient.ToolCall("next", "terminal", """{"command":"touch result"}"""))
        assertTrue(JSONObject(next.content).getBoolean("ok"))
    }

    @Test fun compoundWritesAndUnknownCommandsStillNeedVerification() {
        for (command in listOf("find / -delete", "find / -exec touch x ;", "ls > file",
            "echo $(touch x)", "cat x | sh", "ls; rm x", "curl -X POST https://example.org")) {
            assertFalse(command, TerminalRecovery.readOnly(JSONObject().put("command", command)))
        }
        val work = WorkSession(WorkStore(temp.newFolder()), "chat", "run", "change")
        var calls = 0
        val executor = work.wrap(AgentModelClient.ToolExecutor {
            calls++
            AgentModelClient.ToolResult("""{"ok":false,"timed_out":true}""")
        })
        val call = AgentModelClient.ToolCall("write", "terminal", """{"command":"touch file"}""")
        executor.execute(call)
        assertEquals("TOOL_OUTCOME_UNKNOWN", JSONObject(executor.execute(call).content).getString("code"))
        assertEquals(1, calls)
        val task = work.record()
        task.put("state", "review")
        val decision = checkNotNull(io.github.mangi.eta.ui.components.workDecision(task))
        assertTrue(decision.verify)
        work.store.update(work.taskId) { it.put("state", "review") }
        WorkReview.confirmOutcome(work.store, work.taskId, decision.requestId)
        assertNull(io.github.mangi.eta.ui.components.workDecision(work.record()))
        assertEquals(1, calls)
    }

    @Test fun longJobStartsOnceAndPollsTheSameId() {
        val actions = mutableListOf<String>()
        val executor = AgentModelClient.ToolExecutor { call ->
            assertEquals("terminal_job", call.name)
            val parameters = JSONObject(call.argumentsJson)
            actions += parameters.getString("action")
            if (actions.size > 1) assertEquals("job1", parameters.getString("job_id"))
            AgentModelClient.ToolResult(JSONObject().put("ok", true).put("job_id", "job1")
                .put("running", actions.size < 3).put("exit_code", 0).put("output", "done").toString())
        }
        val args = JSONObject().put("command", "make").put("timeout_ms", 180000)
        val result = TerminalRecovery.execute(AgentModelClient.ToolCall("long", "terminal", args.toString()), args, executor, true)
        assertEquals(listOf("start", "wait", "wait", "read"), actions)
        assertEquals("done", JSONObject(result.content).getString("output"))
    }

    @Test fun downloadRetriesAreLimitedToOneIsolatedTransfer() {
        val command = "curl -fL -o /workspace/package.zip https://example.org/package.zip"
        val checked = checkNotNull(TerminalRecovery.checkedDownload(command))
        assertTrue(checked.contains("unzip -tqq"))
        assertTrue(checked.indexOf("unzip") < checked.indexOf("mv -f"))
        assertNull(TerminalRecovery.checkedDownload("$command && deploy"))
        assertNull(TerminalRecovery.checkedDownload("curl -X POST https://example.org"))
    }

    @Test fun unknownEffectsAllowJobObservationButNeverStartOrStop() {
        val store = WorkStore(temp.newFolder("job-observation"))
        store.configure(JSONObject().put("restricted", true))
        val work = WorkSession(store, "chat", "run", "inspect job")
        store.update(work.taskId) { it.put("operations", JSONArray().put(
            JSONObject().put("id", "uncertain").put("tool", "terminal").put("state", "unknown"))) }
        var calls = 0
        val raw = AgentModelClient.ToolExecutor {
            calls++
            AgentModelClient.ToolResult("{\"ok\":true,\"running\":true,\"job_id\":\"job-1\",\"wait_timed_out\":true}")
        }
        fun call(action: String) = JSONObject(work.wrap(raw).execute(AgentModelClient.ToolCall(
            "observe-$action", "terminal_job", JSONObject().put("action", action).put("job_id", "job-1").toString())).content)
        for (action in listOf("list", "read", "wait")) assertTrue(call(action).getBoolean("ok"))
        for (action in listOf("start", "stop")) assertEquals("TOOL_OUTCOME_UNKNOWN", call(action).getString("code"))
        assertEquals(3, calls)
        assertEquals("unknown", work.record().getJSONArray("operations").getJSONObject(0).getString("state"))
        assertEquals(0, work.record().getJSONArray("pending").length())
    }
    @Test fun timedOutFileReadDoesNotBecomeAnUnknownSideEffect() {
        val store = WorkStore(temp.newFolder("read-timeout"))
        val work = WorkSession(store, "chat", "run", "inspect")
        val raw = AgentModelClient.ToolExecutor { call ->
            AgentModelClient.ToolResult(if (call.name == "read_file")
                "{\"ok\":false,\"code\":\"FILE_TIMEOUT\",\"timed_out\":true}" else "{\"ok\":true}")
        }
        work.wrap(raw).execute(AgentModelClient.ToolCall("read", "read_file", "{}"))
        assertEquals("failed", work.record().getJSONArray("operations").getJSONObject(0).getString("state"))
        val next = work.wrap(raw).execute(AgentModelClient.ToolCall("next", "terminal", "{\"command\":\"echo next\"}"))
        assertTrue(JSONObject(next.content).getBoolean("ok"))
    }
    @Test fun explicitContinueResumesPlanAndEvidenceInTheSameConversation() {
        val f = fixture()
        val target = File(f.root, "proof").apply { writeText("verified") }
        assertTrue(f.call("read_file", f.args(target.path), "previous-proof").getBoolean("ok"))
        val plan = JSONObject().put("plan", JSONArray().put(JSONObject().put("id", "a")
            .put("step", "inspect").put("status", "in_progress")))
        assertTrue(f.call("update_plan", plan).getBoolean("ok"))
        f.work.finish(false, "interrupted")
        val resumed = WorkSession(f.store, "chat", "new-run", "继续")
        assertEquals(f.work.taskId, resumed.taskId)
        assertEquals(1, resumed.record().getJSONArray("steps").length())
        plan.getJSONArray("plan").getJSONObject(0).put("status", "completed")
            .put("evidence_ids", JSONArray().put("previous-proof"))
        val result = resumed.wrap(f.raw).execute(AgentModelClient.ToolCall("finish-plan", "update_plan", plan.toString()))
        assertTrue(result.content, JSONObject(result.content).getBoolean("ok"))
        assertNotEquals(f.work.taskId, WorkSession(f.store, "other-chat", "other-run", "继续").taskId)
        assertNotEquals(f.work.taskId, WorkSession(f.store, "chat", "different-run", "开始另一项工作").taskId)
    }
    private class Fixture(val root: File, val store: WorkStore) {
        val work = WorkSession(store, "chat", "run", "edit project")
        var commandCalls = 0
        var crashAfterWrite = false
        var deleteBeforeFailure = false
        val backend = LocalFileToolBackend(root)
        val raw = AgentModelClient.ToolExecutor { call ->
            val args = JSONObject(call.argumentsJson)
            val content = when (call.name) {
                "terminal" -> { commandCalls++; "{\"ok\":true,\"exit_code\":0}" }
                "update_plan" -> AgentPlanTool.result(args)
                else -> {
                    val response = if (deleteBeforeFailure && call.name == "write_file") {
                        File(args.getString("path")).delete()
                        "{\"ok\":false,\"code\":\"FILE_CHANGED\"}"
                    } else FileToolDispatcher.execute(ProjectFileBackend(backend, work.fileRoot("android") ?: root.path), call.name, args)
                    if (crashAfterWrite && call.name == "write_file") throw IllegalStateException("simulated post-write interruption")
                    response
                }
            }
            AgentModelClient.ToolResult(content)
        }
        init { work.attach(raw); work.initializeContext() }
        fun call(name: String, args: JSONObject, id: String = "call-${System.nanoTime()}"): JSONObject =
            JSONObject(work.wrap(raw).execute(AgentModelClient.ToolCall(id, name, args.toString())).content)
        fun args(path: String) = JSONObject().put("path", path).put("environment", "android")
    }
    private fun fixture(): Fixture {
        val root = temp.newFolder("p-${System.nanoTime()}")
        val store = WorkStore(temp.newFolder("s-${System.nanoTime()}"))
        store.configure(JSONObject().put("project_root", root.path).put("project_environment", "android").put("restricted", true).put("repeat_limit", 0))
        return Fixture(root, store)
    }
    @Test fun approvalIsConcreteExpiringAndConsumedExactlyOnce() {
        val f = fixture()
        val command = JSONObject().put("command", "echo approved")
        assertEquals("APPROVAL_REQUIRED", f.call("terminal", command).getString("code"))
        assertEquals(0, f.commandCalls)
        val pending = f.work.record().getJSONArray("pending").getJSONObject(0)
        WorkReview.approve(f.store, f.work.taskId, pending.getString("id"), true)
        assertTrue(f.call("terminal", command).getBoolean("ok"))
        assertEquals(1, f.commandCalls)
        assertEquals("APPROVAL_REQUIRED", f.call("terminal", command).getString("code"))
        assertEquals(1, f.commandCalls)
    }
    @Test fun filesHaveDurableBeforeImagesAndRefuseStaleOverwriteOrRollback() {
        val f = fixture()
        val target = File(f.root, "code.txt").apply { writeText("before") }
        val args = f.args(target.path).put("content", "after")
        assertEquals("FILE_REVISION_REQUIRED", f.call("write_file", args).getString("code"))
        args.put("expected_revision", f.backend.stat(target.path).revision)
        assertTrue(f.call("write_file", args).getBoolean("ok"))
        val change = f.work.record().getJSONArray("changes").getJSONObject(0)
        assertEquals("before", f.store.content(f.work.taskId, change.getString("before_hash")))
        assertEquals("after", f.store.content(f.work.taskId, change.getString("after_hash")))
        target.writeText("user edit")
        fails { f.work.restore(change) }
        assertEquals("user edit", target.readText())
        assertEquals("FILE_CHANGED", f.call("write_file", args).getString("code"))
    }
    @Test fun newlyCreatedFilesCanBeRevertedWithoutOverwritingAnotherVersion() {
        val f = fixture()
        val target = File(f.root, "new.txt")
        assertTrue(f.call("write_file", f.args(target.path).put("content", "new")).getBoolean("ok"))
        val change = f.work.record().getJSONArray("changes").getJSONObject(0)
        assertFalse(change.getBoolean("existed"))
        assertEquals("rolled_back", f.work.restore(change).getString("status"))
        assertFalse(target.exists())
    }
    @Test fun postWriteCrashKeepsOriginalAndBlocksFurtherSideEffectsAfterRestart() {
        val f = fixture()
        val target = File(f.root, "edit.txt").apply { writeText("before") }
        f.crashAfterWrite = true
        fails { f.call("write_file", f.args(target.path).put("content", "after").put("expected_revision", f.backend.stat(target.path).revision)) }
        assertEquals("after", target.readText())
        val record = f.work.record()
        assertEquals("unknown", record.getJSONArray("operations").getJSONObject(0).getString("state"))
        assertEquals("before", f.store.content(f.work.taskId, record.getJSONArray("changes").getJSONObject(0).getString("before_hash")))
        f.store.update(f.work.taskId) { it.put("state", "running").put("epoch", "previous-process") }
        WorkReview.reconcileStale(f.store)
        val resumed = WorkSession(WorkStore(f.store.directory), "chat", "resumed", "[[eta-task:${f.work.taskId}]] continue")
        resumed.attach(f.raw)
        val result = resumed.wrap(f.raw).execute(AgentModelClient.ToolCall("blocked", "terminal", "{\"command\":\"echo unsafe > output.txt\"}"))
        assertEquals("TOOL_OUTCOME_UNKNOWN", JSONObject(result.content).getString("code"))
        assertEquals(0, f.commandCalls)
    }
    @Test fun failedWriteWithMissingOriginalCannotBeReportedAsRolledBack() {
        val f = fixture()
        val target = File(f.root, "missing-original.txt").apply { writeText("original") }
        val revision = f.backend.stat(target.path).revision
        f.deleteBeforeFailure = true
        assertFalse(f.call("write_file", f.args(target.path).put("content", "new").put("expected_revision", revision)).getBoolean("ok"))
        f.work.finish(true, "model stopped")
        val record = f.work.record()
        assertEquals("review", record.getString("state"))
        val change = record.getJSONArray("changes").getJSONObject(0)
        assertEquals("applying", change.getString("status"))
        assertEquals("original", f.store.content(f.work.taskId, change.getString("before_hash")))
    }
    @Test fun failedToolDoesNotBecomeSuccessfulJustBecauseTheModelStops() {
        val store = WorkStore(temp.newFolder("failed-tool"))
        val work = WorkSession(store, "chat", "run", "do work")
        val raw = AgentModelClient.ToolExecutor { AgentModelClient.ToolResult("{\"ok\":false,\"code\":\"COMMAND_FAILED\"}") }
        work.attach(raw)
        work.wrap(raw).execute(AgentModelClient.ToolCall("failure", "terminal", "{}"))
        work.finish(true, "stopped")
        assertEquals("review", work.record().getString("state"))
    }
    @Test fun completionPreventsAnyLaterSideEffectInTheSameRun() {
        val f = fixture()
        val proof = File(f.root, "proof").apply { writeText("verified") }
        assertTrue(f.call("read_file", f.args(proof.path)).getBoolean("ok"))
        assertTrue(f.call("task_control", JSONObject().put("action", "complete")).getBoolean("ok"))
        val target = File(f.root, "after-completion")
        assertEquals("TASK_COMPLETED", f.call("write_file", f.args(target.path).put("content", "unexpected")).getString("code"))
        assertFalse(target.exists())
        assertEquals("completed", f.work.record().getString("state"))
    }
    @Test fun completedPlanRequiresActualEvidenceAndValidDependencies() {
        val f = fixture()
        val target = File(f.root, "file").apply { writeText("verified") }
        val invalid = JSONObject().put("plan", JSONArray().put(JSONObject().put("id", "a").put("step", "finish").put("status", "completed")))
        assertEquals("STEP_EVIDENCE_REQUIRED", f.call("update_plan", invalid).getString("code"))
        assertTrue(f.call("read_file", f.args(target.path), "read-proof").getBoolean("ok"))
        val plan = JSONObject().put("plan", JSONArray().put(JSONObject().put("id", "a").put("step", "inspect").put("status", "completed")
            .put("evidence_ids", JSONArray().put("read-proof"))))
        assertTrue(f.call("update_plan", plan).getBoolean("ok"))
        plan.getJSONArray("plan").getJSONObject(0).put("depends_on", JSONArray().put("a"))
        assertEquals("INVALID_STEP_DEPENDENCIES", f.call("update_plan", plan).getString("code"))
    }
    @Test fun projectKnowledgeInitialRevisionIsStableAndConcurrentEditsConflict() {
        val f = fixture()
        val first = f.call("project_memory", JSONObject().put("action", "search"))
        val revision = first.getString("revision")
        assertEquals(revision, f.call("project_memory", JSONObject().put("action", "search")).getString("revision"))
        val put = JSONObject().put("action", "put").put("text", "project fact").put("source", "read-proof").put("revision", revision)
        assertTrue(f.call("project_memory", put).getBoolean("ok"))
        assertFalse(f.call("project_memory", put).getBoolean("ok"))
        val result = f.call("project_memory", JSONObject().put("action", "search").put("query", "fact"))
        assertEquals(1, result.getJSONArray("items").length())
    }
}
