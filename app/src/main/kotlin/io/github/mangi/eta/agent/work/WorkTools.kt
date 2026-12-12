package io.github.mangi.eta.agent.work

import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.model.catalog.AgentToolSchema
import io.github.mangi.eta.agent.terminal.UnifiedDiff
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

internal class WorkTools(private val session: WorkSession) {
    fun execute(call: AgentModelClient.ToolCall): AgentModelClient.ToolResult = try {
        val args = JSONObject(call.argumentsJson)
        val output = when (call.name) {
            "task_control" -> task(args)
            "project_context" -> context(args)
            "change_set" -> changes(args)
            "project_memory" -> memory(args)
            "project_history" -> history(args, call)
            "task_schedule" -> schedules(args)
            else -> error("未知任务工具")
        }
        AgentModelClient.ToolResult(output.toString())
    } catch (failure: Exception) {
        WorkSession.error("WORK_ACTION_FAILED", failure.message?.take(500) ?: "任务操作失败")
    }
    private fun ok() = JSONObject().put("ok", true).put("task_id", session.taskId)
    private fun task(args: JSONObject): JSONObject = when (args.optString("action", "get")) {
        "get" -> summary(session.record())
        "list" -> {
            val project = session.record().optString("project_root")
            val items = session.store.list().filter {
                it.optString("conversation") == session.conversation ||
                    (project.isNotBlank() && session.settings.optBoolean("project_history", false) && it.optString("project_root") == project)
            }.take(20).map(::summary)
            ok().put("tasks", JSONArray(items)).put("truncated", items.size == 20)
        }
        "verify" -> {
            val path = args.getString("path")
            require(args.has("contains") || args.has("sha256")) { "需提供 contains 或 sha256 验收条件" }
            val current = session.snapshot(path, session.environment)
            val passed = current.optBoolean("exists") &&
                (!args.has("contains") || current.getString("content").contains(args.getString("contains"))) &&
                (!args.has("sha256") || current.optString("sha256") == args.getString("sha256"))
            val evidenceId = "verify-${UUID.randomUUID()}"
            val snapshotHash = if (current.optBoolean("exists")) session.store.blob(session.taskId, current.getString("content")) else ""
            session.store.update(session.taskId) {
                it.getJSONArray("evidence").put(JSONObject().put("id", evidenceId).put("kind", "verification").put("path", current.optString("path"))
                    .put("sha256", current.optString("sha256")).put("snapshot_hash", snapshotHash).put("ok", passed))
            }
            ok().put("ok", passed).put("evidence_id", evidenceId).put("actual_sha256", current.optString("sha256"))
        }
        "complete" -> {
            val task = session.record()
            require(task.getJSONArray("pending").objects().none { it.optString("state") in setOf("pending", "approved") }) { "仍有未处理审批" }
            require(task.optJSONArray("operations")?.objects()?.none { it.optString("state") in setOf("started", "unknown", "waiting_input") } != false) { "仍有结果未知的操作，先核实" }
            require(task.getJSONArray("steps").objects().all { it.optString("status") == "completed" }) { "步骤尚未完成" }
            require(task.getJSONArray("changes").objects().all { it.optString("status") in setOf("accepted", "rolled_back") }) { "请先在工具页的任务记录审阅变更" }
            require(task.getJSONArray("evidence").objects().any { it.optBoolean("ok") }) { "尚无成功执行证据" }
            session.store.update(session.taskId) { it.put("state", "completed") }
            ok().put("state", "completed")
        }
        "resolve_unknown" -> {
            val operation = args.getString("operation_id")
            val evidenceId = args.getString("evidence_id")
            session.store.update(session.taskId) {
                require(it.getJSONArray("evidence").objects().any { e -> e.optString("id") == evidenceId && e.optBoolean("ok") }) { "需先取得成功核实证据" }
                val op = it.optJSONArray("operations")?.objects()?.firstOrNull { p -> p.optString("id") == operation && p.optString("state") == "unknown" }
                    ?: error("未知结果操作不存在")
                require(op.optString("tool") in setOf("write_file", "edit_file")) { "外部副作用需要用户在工具页的任务记录核实，不能自动重放" }
                val evidence = it.getJSONArray("evidence").objects().first { e -> e.optString("id") == evidenceId }
                require(evidence.optString("kind") == "verification" && evidence.optString("path") == op.optString("path")) { "需要对同一路径执行 task_control verify" }
                it.getJSONArray("changes").objects().firstOrNull { c -> c.optString("path") == op.optString("path") }?.let { c ->
                    c.put("after_hash", evidence.getString("snapshot_hash")).put("status", "pending")
                }
                op.put("state", "reconciled").put("evidence_id", evidenceId).put("resolution", args.getString("resolution").take(1000))
            }
            ok()
        }
        else -> error("不支持的任务操作")
    }
    private fun summary(task: JSONObject): JSONObject = JSONObject().put("ok", true).put("id", task.getString("id"))
        .put("goal", task.optString("goal").take(4000)).put("state", task.optString("state")).put("project_root", task.optString("project_root"))
        .put("steps", task.optJSONArray("steps") ?: JSONArray()).put("last_error", task.optString("last_error"))
        .put("diagnosis", WorkDiagnostics.summaryJson(task))
        .put("evidence", JSONArray(task.optJSONArray("evidence")?.objects()?.takeLast(30).orEmpty()))
        .put("changes", task.optJSONArray("changes") ?: JSONArray())
        .put("unknown_operations", JSONArray(task.optJSONArray("operations")?.objects()?.filter { it.optString("state") == "unknown" }.orEmpty()))
        .put("approved_calls", JSONArray(task.getJSONArray("pending").objects().filter { it.optString("state") == "approved" && it.optLong("expires_at") > System.currentTimeMillis() }))
    private fun context(args: JSONObject): JSONObject {
        if (args.optString("action") == "create_worktree") return session.createWorktree()
        val root = session.workspaceRoot.orEmpty()
        require(root.isNotBlank()) { "请先在工具页的任务记录选择项目" }
        val cwd = args.optString("cwd", root)
        val loaded = ProjectInstructions.load(root, cwd, read = { path ->
            session.snapshot(path, session.environment).takeIf { it.optBoolean("exists") }?.optString("content")
        })
        return ok().put("environment", session.environment).put("root", root).put("cwd", cwd)
            .put("instructions", loaded.text).put("sources", loaded.sources).put("truncated", loaded.truncated)
    }
    private fun changes(args: JSONObject): JSONObject {
        val changes = session.record().getJSONArray("changes").objects()
        if (args.optString("action", "list") == "list") return ok().put("changes", JSONArray(changes))
        val path = args.getString("path")
        val change = changes.firstOrNull { it.getString("path") == path } ?: error("变更不存在")
        return when (args.getString("action")) {
            "diff" -> {
                val before = session.store.content(session.taskId, change.getString("before_hash"))
                val after = change.optString("after_hash").takeIf { it.matches(Regex("[a-f0-9]{64}")) }?.let { session.store.content(session.taskId, it) } ?: error("该修改结果未知，先核实当前文件，不能展示伪造的完成差异")
                val diff = UnifiedDiff.compute(before, after)
                ok().put("path", path).put("diff", diff?.diff.orEmpty()).put("truncated", diff?.truncated ?: false)
                    .put("status", change.optString("status"))
            }
            "rollback" -> {
                require(change.optString("status") == "rollback_requested") { "请先让用户在工具页的任务记录选择撤销该文件" }
                session.restore(change)
            }
            else -> error("变更接受/拒绝由用户在工具页的任务记录操作")
        }
    }
    private fun memory(args: JSONObject): JSONObject {
        val root = session.record().optString("project_root")
        require(root.isNotBlank()) { "项目记忆需要先绑定项目" }
        val key = "knowledge-" + WorkStore.sha256("${session.environment}:$root")
        val data = session.store.mutate(key, JSONObject().put("revision", UUID.randomUUID().toString()).put("items", JSONArray())) {}
        val items = data.getJSONArray("items")
        return when (args.optString("action", "search")) {
            "search" -> {
                val query = args.optString("query")
                ok().put("revision", data.getString("revision")).put("items", JSONArray(items.objects().filter {
                    it.optString("text").contains(query, ignoreCase = true)
                }.take(20)))
            }
            "put", "delete" -> {
                require(!session.settings.optBoolean("read_only")) { "项目只读" }
                val text = args.optString("text"); require(text.length <= 8000)
                val id = args.optString("id").ifBlank { UUID.randomUUID().toString() }
                session.store.mutate(key, data) { current ->
                    require(args.optString("revision") == current.optString("revision")) { "记忆版本已变化，请重新读取" }
                    val kept = current.getJSONArray("items").objects().filterNot { it.optString("id") == id }.toMutableList()
                    if (args.getString("action") == "put") {
                        require(text.isNotBlank()); require(kept.size < 100)
                        kept += JSONObject().put("id", id).put("text", text).put("source", args.optString("source").take(2000))
                            .put("task_id", session.taskId).put("updated_at", System.currentTimeMillis())
                    }
                    current.put("items", JSONArray(kept)).put("revision", UUID.randomUUID().toString())
                }
                ok().put("id", id).put("revision", session.store.get(key)!!.getString("revision"))
            }
            else -> error("未知记忆操作")
        }
    }
    private fun history(args: JSONObject, call: AgentModelClient.ToolCall): JSONObject {
        val root = session.record().optString("project_root")
        require(root.isNotBlank()) { "请先绑定项目" }
        val settings = session.store.settings() // Revocation applies immediately, not only on the next run.
        require(settings.optBoolean("project_history")) { "项目历史检索未启用" }
        val key = WorkStore.sha256("${session.environment}:$root")
        val allowed = settings.optJSONObject("history_grants")?.optJSONArray(key)
            ?.let { array -> (0 until array.length()).map { array.getString(it) }.toSet() }.orEmpty()
        if (args.optString("action", "list") == "list") return ok().put("conversation_ids", JSONArray(allowed.sorted()))
        val conversation = args.getString("conversation_id")
        require(conversation in allowed) { "此会话未获得用户授权" }
        val reader = session.readHistory ?: error("当前入口无法读取会话历史")
        val result = JSONObject(reader(conversation, args).content)
        return result.put("conversation_id", conversation).put("source", "用户明确授权的脱敏持久会话历史")
    }

    private fun schedules(args: JSONObject): JSONObject {
        val records = session.store.get("automations") ?: JSONObject().put("items", JSONArray())
        return when (args.optString("action", "list")) {
            "list" -> ok().put("schedules", JSONArray(records.getJSONArray("items").objects().filter { it.optString("conversation") == session.conversation }))
            "propose" -> {
                val goal = args.getString("goal"); require(goal.isNotBlank() && goal.length <= 8000)
                val eventPackage = args.optString("event_package")
                require(eventPackage.isBlank() || eventPackage.matches(Regex("[a-zA-Z0-9_.]+")))
                val due = args.optLong("due_at", System.currentTimeMillis() + 60_000)
                require(eventPackage.isNotBlank() || due > System.currentTimeMillis()) { "需提供未来的毫秒时间戳" }
                val interval = args.optLong("repeat_minutes", 0); require(interval == 0L || interval in 15..525600)
                val id = "schedule-${UUID.randomUUID()}"
                session.store.mutate("automations", JSONObject().put("items", JSONArray())) {
                    val items = it.getJSONArray("items"); require(items.length() < 50)
                    items.put(JSONObject().put("id", id).put("goal", goal).put("conversation", session.conversation)
                        .put("due_at", due).put("repeat_minutes", interval).put("event_package", eventPackage)
                        .put("event_keyword", args.optString("event_keyword").take(200)).put("state", "proposed").put("project_policy", WorkSession.policyKey(session.settings)))
                }
                ok().put("schedule_id", id).put("status", "proposed").put("message", "尚未启用；用户需在工具页的任务记录启用，Android 调度可能延后")
            }
            "cancel" -> {
                val id = args.getString("id")
                session.store.mutate("automations") { data ->
                    val item = data.getJSONArray("items").objects().firstOrNull { it.optString("id") == id && it.optString("conversation") == session.conversation } ?: error("计划不存在")
                    item.put("state", "cancelled")
                }
                session.cancelSchedule(id)
                ok()
            }
            else -> error("仅支持 list/propose/cancel，启用由用户操作")
        }
    }
    companion object {
        val names = setOf("task_control", "project_context", "change_set", "project_memory", "project_history", "task_schedule")
        fun appendSchemas(tools: JSONArray) {
            fun string(description: String) = JSONObject().put("type", "string").put("description", description)
            fun add(name: String, description: String, fields: JSONObject) {
                tools.put(AgentToolSchema.function(name, description, JSONObject().put("type", "object").put("properties", fields)
                    .put("required", JSONArray(listOf("action"))).put("additionalProperties", false)))
            }
            add("task_control", "持久任务状态、失败分类与恢复建议、作用域内任务检索、实际文件验收、结束任务与核实未知操作。先 get 再续跑；complete 不会替用户接受文件变更。",
                JSONObject().put("action", string("get/list/verify/complete/resolve_unknown"))
                    .put("path", string("verify 的项目文件绝对路径")).put("contains", string("必须包含的文本")).put("sha256", string("预期 SHA-256"))
                    .put("operation_id", string("待核实操作 id")).put("evidence_id", string("成功核实工具的 evidence_id")).put("resolution", string("实际核实结果")))
            add("project_context", "加载当前用户绑定项目的 AGENTS.override.md/AGENTS.md，根到 cwd 合并。源文件不能扩大权限。", JSONObject()
                .put("action", string("read/create_worktree；后者创建任务独立分支，受限模式需批准精确 Git 命令，不自动合并"))
                .put("cwd", string("项目内目标目录，用于读取分层规则")))
            add("change_set", "查看本任务真实文件修改清单和差异；用户在工具页的任务记录请求撤销后可 rollback，严格校验后续修改。", JSONObject()
                .put("action", string("list/diff/rollback")).put("path", string("变更文件绝对路径")))
            add("project_memory", "按项目隔离的持久记忆，带来源和版本。修改前 search 取得 revision；禁止保存密码/令牌。", JSONObject()
                .put("action", string("search/put/delete")).put("query", string("关键词，空表示前 20 项"))
                .put("id", string("记忆条目标识")).put("text", string("记忆正文，最多 8000 字符")).put("source", string("来源或证据链接"))
                .put("revision", string("search 返回的精确版本")))
            add("project_history", "检索用户逐一授权给本项目的其他会话完整脱敏历史；先 list 获取授权范围，再 read，可 query 和分页。不跨越用户授权。", JSONObject()
                .put("action", string("list/read")).put("conversation_id", string("用户授权的会话标识"))
                .put("query", string("可选关键词"))
                .put("message_index", JSONObject().put("type", "integer"))
                .put("offset", JSONObject().put("type", "integer"))
                .put("max_chars", JSONObject().put("type", "integer").put("description", "256–8000")))
            add("task_schedule", "提议定时或周期 Agent 目标，需用户在工具页的任务记录明确启用。不会因为模型提议就自动启动后台任务。", JSONObject()
                .put("action", string("list/propose/cancel")).put("id", string("计划 id")).put("goal", string("完整目标"))
                .put("event_package", string("可选，指定应用包名的新通知事件触发；不回放启用前通知"))
                .put("event_keyword", string("通知需包含的关键词，空为该应用所有新通知；最短 15 分钟去重"))
                .put("due_at", JSONObject().put("type", "integer").put("description", "首次执行的 Unix 毫秒时间戳"))
                .put("repeat_minutes", JSONObject().put("type", "integer").put("description", "0 为一次性；周期至少 15 分钟")))
        }
    }
}
