package io.github.mangi.eta.agent.work

import android.content.Context
import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.tool.AgentLocalTools
import io.github.mangi.eta.core.AndroidAgentLogger
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** Explicit user review actions do not require another model call and never replay arbitrary tool calls. */
internal object WorkReview {
    fun reconcileStale(store: WorkStore): List<JSONObject> = store.list().map { reconcileTask(store, it) }

    fun reconcileTask(store: WorkStore, task: JSONObject): JSONObject =
        if (task.optString("state") in setOf("running", "reviewing") && task.optString("epoch") != WorkSession.epoch) {
            store.update(task.getString("id")) {
                if (it.optString("state") !in setOf("running", "reviewing") || it.optString("epoch") == WorkSession.epoch) return@update
                it.put("state", "interrupted")
                it.optJSONArray("operations")?.objects()?.filter { op -> op.optString("state") == "started" }?.forEach { op -> op.put("state", if (op.optBoolean("verification_read")) "failed" else "unknown") }
            }
        } else task
    fun confirmOutcome(store: WorkStore, id: String, operationId: String) = store.update(id) { task ->
        require(task.optString("state") !in setOf("running", "reviewing", "completed")) { "任务状态已变化" }
        val op = task.optJSONArray("operations")?.objects()?.firstOrNull {
            it.optString("id") == operationId && it.optString("state") == "unknown"
        } ?: error("该操作已处理")
        op.put("state", "reconciled").put("reconciled_by_user_at", System.currentTimeMillis())
    }

    fun approve(store: WorkStore, taskId: String, approvalId: String, allow: Boolean, expectedPending: Boolean = false) = store.update(taskId) {
        val item = it.getJSONArray("pending").objects().firstOrNull { p -> p.optString("id") == approvalId && p.optString("state") in setOf("pending", "approved") } ?: error("审批已失效")
        if (expectedPending) require(it.optString("state") == "awaiting_approval" && item.optString("state") == "pending") { "请求已变更，请重新选择" }
        require(!allow || item.optString("state") == "pending") { "该审批已经处理" }
        item.put("state", if (allow) "approved" else "denied").put("expires_at", System.currentTimeMillis() + 10 * 60_000)
        it.put("state", "blocked")
    }
    fun acceptOrRollback(context: Context, taskId: String, key: String, rollback: Boolean) {
        val store = WorkStore.open(context)
        val task = store.get(taskId) ?: error("任务不存在")
        require(task.optString("state") != "running") { "请先停止正在执行的任务" }
        val change = task.getJSONArray("changes").objects().first { it.getString("key") == key }
        require(change.optString("after_hash").matches(Regex("[a-f0-9]{64}"))) { "该修改结果未知，需先核实" }
        if (rollback) require(!store.settings().optBoolean("read_only")) { "请先关闭项目只读模式" }
        val path = change.getString("path")
        val env = change.getString("environment")
        val identity = change.optString("identity").ifBlank { null }
        // Review is confined to this explicit file's directory, not a potentially changed current project.
        val parent = File(path).parent ?: error("无法审阅根目录")
        val owner = UUID.randomUUID().toString()
        var previousState = "review"
        store.update(taskId) {
            require(it.optString("state") !in setOf("running", "reviewing")) { "任务仍在执行或审阅" }
            previousState = it.optString("state")
            it.put("state", "reviewing").put("review_owner", owner).put("epoch", WorkSession.epoch)
        }
        val executor = try {
            AgentLocalTools(context, AndroidAgentLogger, projectFileRoot = { requested ->
                require(requested == env) { "文件环境不匹配" }; parent
            })
        } catch (failure: Throwable) {
            store.update(taskId) { if (it.optString("review_owner") == owner) { it.put("state", previousState); it.remove("review_owner") } }
            throw failure
        }
        try {
            fun invoke(name: String, args: JSONObject) = executor.execute(AgentModelClient.ToolCall("review-${UUID.randomUUID()}", name, args.toString()))
            val current = WorkFiles.read(path, env, identity, parent, ::invoke)
            require(current.optBoolean("exists") && current.getString("sha256") == change.getString("after_hash")) { "文件已被后续修改，拒绝覆盖或接受旧快照" }
            if (rollback) {
                val args = JSONObject().put("path", path).put("environment", env).put("expected_revision", current.getString("revision")).put("expected_sha256", current.getString("sha256"))
                identity?.let { args.put("identity", it) }
                val result = if (change.optBoolean("existed")) {
                    args.put("content", store.content(taskId, change.getString("before_hash")))
                    JSONObject(invoke("write_file", args).content)
                } else {
                    args.put("expected_sha256", current.getString("sha256"))
                    JSONObject(invoke("delete_file", args).content)
                }
                require(result.optBoolean("ok")) { "撤销失败：${result.optString("code")}" }
                val verified = WorkFiles.read(path, env, identity, parent, ::invoke)
                require(if (change.optBoolean("existed")) verified.optString("sha256") == change.getString("before_hash") else !verified.optBoolean("exists")) { "撤销后状态尚未确认" }
            }
            store.update(taskId) { updated ->
                require(updated.optString("state") == "reviewing" && updated.optString("review_owner") == owner) { "审阅归属已变化，请核实文件状态" }
                updated.getJSONArray("changes").objects().first { it.getString("key") == key }
                    .put("status", if (rollback) "rolled_back" else "accepted")
            }
        } finally {
            executor.close()
            store.update(taskId) { if (it.optString("review_owner") == owner) { it.put("state", previousState); it.remove("review_owner") } }
        }
    }
    fun observeCurrent(context: Context, taskId: String, key: String) {
        val store = WorkStore.open(context)
        val task = store.get(taskId) ?: error("任务不存在")
        require(task.optString("state") !in setOf("running", "reviewing")) { "请先停止任务" }
        val change = task.getJSONArray("changes").objects().first { it.getString("key") == key }
        val path = change.getString("path"); val env = change.getString("environment")
        val parent = File(path).parent ?: error("路径无效")
        val executor = AgentLocalTools(context, AndroidAgentLogger, projectFileRoot = { requested -> require(requested == env); parent })
        try {
            val current = WorkFiles.read(path, env, change.optString("identity").ifBlank { null }, parent) { name, args ->
                executor.execute(AgentModelClient.ToolCall("observe-${UUID.randomUUID()}", name, args.toString()))
            }
            require(current.optBoolean("exists") || !change.optBoolean("existed")) { "原文件目前不存在，请先人工核实删除原因" }
            val hash = store.blob(taskId, current.optString("content"))
            store.update(taskId) { record ->
                require(record.optString("state") !in setOf("running", "reviewing")) { "任务已重新开始" }
                record.getJSONArray("changes").objects().first { it.getString("key") == key }
                    .put("after_hash", hash).put("observed_by_user_at", System.currentTimeMillis())
                    .put("status", if (current.optBoolean("exists")) "pending" else "rolled_back")
            }
        } finally { executor.close() }
    }
    fun submitMcpInput(store: WorkStore, id: String, text: String, operationId: String? = null) = store.update(id) { task ->
        val pending = task.optJSONObject("pending_mcp") ?: error("没有等待的远程请求")
        if (operationId != null) require(task.optString("state") == "awaiting_input" &&
            pending.optString("operation_id") == operationId && !pending.has("approved_inputs")) { "远程请求已变更" }
        val contract = pending.optJSONObject("continuation") ?: error("服务器未提供可验证续接合同，请先人工处理并核实")
        val input = JSONObject(text)
        McpContinuation.validateInput(contract, input)
        pending.put("approved_inputs", input).put("user_submitted_at", System.currentTimeMillis())
    }
    fun grantHistory(store: WorkStore, task: JSONObject, allow: Boolean) {
        val root = task.optString("project_root"); require(root.isNotBlank())
        val key = WorkStore.sha256("${task.optString("project_environment")}:$root")
        store.mutate("settings") { settings ->
            val grants = settings.optJSONObject("history_grants") ?: JSONObject().also { settings.put("history_grants", it) }
            val old = grants.optJSONArray(key)?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty().toMutableSet()
            if (allow) { require(old.size < 100) { "单项目最多授权 100 个会话" }; old += task.getString("conversation") } else old -= task.getString("conversation")
            grants.put(key, org.json.JSONArray(old.sorted()))
        }
    }
    fun acceptTask(store: WorkStore, id: String) = store.update(id) {
        require(it.optString("state") !in setOf("running", "reviewing")) { "请先停止任务" }
        require(it.getJSONArray("changes").objects().all { c -> c.optString("status") in setOf("accepted", "rolled_back") }) { "请先逐项审阅变更" }
        require(it.optJSONArray("operations")?.objects()?.none { op -> op.optString("state") in setOf("started", "unknown", "waiting_input") } != false) { "仍有结果未知的操作" }
        require(it.getJSONArray("pending").objects().none { p -> p.optString("state") in setOf("pending", "approved") }) { "仍有未处理授权" }
        it.put("state", "completed").put("accepted_by_user_at", System.currentTimeMillis())
    }
}
