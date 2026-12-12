package io.github.mangi.eta.agent.work

import io.github.mangi.eta.agent.model.provider.AgentModelClient
import org.json.JSONArray
import org.json.JSONObject

/** Persist classifications, never tool arguments, stdout, provider messages or credentials. */
internal object WorkDiagnostics {
    const val RETAINED_FAILURES = 40

    enum class Kind(val title: String, val advice: String) {
        ENVIRONMENT("环境或命令缺失", "检查命令所在环境及工具是否安装；Linux 开发工具请选择 Linux。"),
        PERMISSION("权限或执行身份不匹配", "检查工具授权、执行身份与项目范围，再继续原任务。"),
        TIMEOUT("执行超时", "耗时命令改用后台任务；读取操作缩小范围后重试。"),
        UNKNOWN("操作结果待核实", "先查询实际结果或查看下方待核实操作，核实前不要重放写入。"),
        PROGRESS("连续调用没有进展", "检查后台任务状态或调整执行方案，再继续原任务。"),
        EVIDENCE("计划证据不匹配", "读取当前任务证据，使用成功工具返回的 evidence_id；保留原任务编号。"),
        BUDGET("达到任务预算", "在项目与预算设置中调整相应预算，再继续原任务。"),
        FILE("文件路径或版本问题", "确认文件环境与路径；文件已变化时先重新读取当前版本。"),
        BROWSER("网页元素操作失败", "重新观察页面，确认元素可见且未被遮挡后再操作。"),
        MODEL("模型服务请求失败", "检查模型服务连接、账户额度和请求配置，再继续原任务。"),
        COMMAND("命令返回非零退出码", "查看会话中的命令结果；grep 无匹配也会返回 1，需结合输出判断。"),
        INTERRUPTED("工具执行中断", "先核实工具是否已经生效，再从原任务继续。"),
        OTHER("工具操作失败", "到原会话查看工具结果；旧记录可能没有保存错误分类。"),
    }

    data class Failure(val kind: Kind, val tool: String, val environment: String, val exitCode: Int?)
    data class Summary(
        val counts: Map<Kind, Int>, val recent: List<Failure>,
        val unknown: Int, val approvals: Int, val runFailure: Kind?,
    ) {
        val failures: Int get() = counts.values.sum()
        val headline: String get() = when {
            unknown > 0 -> "${unknown} 项操作结果待核实"
            approvals > 0 -> "${approvals} 项操作等待授权"
            runFailure != null -> runFailure.title
            recent.isNotEmpty() -> recent.first().kind.title
            else -> "暂无失败记录"
        }
    }

    private val codes = mapOf(
        Kind.ENVIRONMENT to setOf("COMMAND_NOT_FOUND", "ENVIRONMENT_UNAVAILABLE", "LINUX_NOT_READY"),
        Kind.PERMISSION to setOf("FILE_ACCESS_DENIED", "ROOT_REQUIRED", "PROJECT_SCOPE_DENIED", "PROJECT_READ_ONLY", "TOOL_DISABLED", "PERMISSION_DENIED", "APPROVAL_REQUIRED"),
        Kind.TIMEOUT to setOf("FILE_TIMEOUT", "WEB_TIMEOUT", "TIMEOUT", "COMMAND_TIMEOUT"),
        Kind.UNKNOWN to setOf("TOOL_OUTCOME_UNKNOWN", "ACTION_OUTCOME_UNKNOWN", "USER_VERIFICATION_REQUIRED", "MCP_CONTINUATION_REQUIRED"),
        Kind.PROGRESS to setOf("TASK_NO_PROGRESS"),
        Kind.EVIDENCE to setOf("STEP_EVIDENCE_REQUIRED", "INVALID_STEP_DEPENDENCIES", "VERIFY_CRITERIA_REQUIRED"),
        Kind.BUDGET to setOf("TASK_TIME_BUDGET", "TASK_TOKEN_BUDGET", "TASK_ROUND_BUDGET"),
        Kind.FILE to setOf("FILE_NOT_FOUND", "NOT_FOUND", "FILE_CHANGED", "FILE_REVISION_REQUIRED", "NOT_UTF8_TEXT", "SNAPSHOT_TOO_LARGE"),
        Kind.BROWSER to setOf("SCRIPT_FAILED"),
        Kind.MODEL to setOf("CONTEXT_OVERFLOW", "HTTP_400", "HTTP_401", "HTTP_403", "HTTP_429", "HTTP_500", "HTTP_502", "HTTP_503", "NETWORK_ERROR", "MODEL_TIMEOUT", "MODEL_CONNECTION_FAILED", "PROVIDER_AUTH_FAILED", "PROVIDER_STREAM_ERROR", "STREAM_INCOMPLETE"),
        Kind.COMMAND to setOf("COMMAND_EXIT_NONZERO", "PROCESS_START_FAILED"),
        Kind.INTERRUPTED to setOf("TOOL_INTERRUPTED", "TASK_EXECUTION_INTERRUPTED", "TASK_POLICY_CHANGED", "CANCELLED", "TOOL_CANCELLED", "SUBAGENT_CANCELLED"),
    )
    private val knownCodes = codes.values.flatten().toSet()
    private fun kind(code: String): Kind = codes.entries.firstOrNull { code in it.value }?.key ?: Kind.OTHER
    private fun knownMessageCode(raw: String): String? {
        val message = raw.take(2000)
        knownCodes.firstOrNull { Regex("(?<![A-Z_])$it(?![A-Z_])").containsMatchIn(message) }?.let { return it }
        if ("外部副作用需要" in message) return "USER_VERIFICATION_REQUIRED"
        if ("512 KiB" in message) return "SNAPSHOT_TOO_LARGE"
        if ("需提供 contains 或 sha256" in message) return "VERIFY_CRITERIA_REQUIRED"
        return Regex("HTTP[ :_]*(400|401|403|429|500|502|503)\\b", RegexOption.IGNORE_CASE)
            .find(message)?.groupValues?.get(1)?.let { "HTTP_$it" }
    }
    private fun safeTool(name: String): String = when {
        name == "MCP工具" || name.startsWith("mcp_") -> "MCP工具"
        name.matches(Regex("[a-z][a-z0-9_]{0,63}")) -> name
        else -> "工具"
    }
    private fun entry(tool: String, code: String, args: JSONObject, result: JSONObject?): JSONObject = JSONObject()
        .put("kind", kind(code).name).put("tool", safeTool(tool))
        .put("environment", args.optString("environment").takeIf { it in setOf("android", "linux") }.orEmpty())
        .also { if (result?.opt("exit_code") is Number) it.put("exit_code", result.optInt("exit_code")) }

    fun recordResult(store: WorkStore, taskId: String, runId: String, call: AgentModelClient.ToolCall, result: AgentModelClient.ToolResult) {
        val json = runCatching { JSONObject(result.content) }.getOrNull() ?: return
        if (json.optBoolean("ok", true)) return
        val args = runCatching { JSONObject(call.argumentsJson) }.getOrDefault(JSONObject())
        val rawCode = json.optString("code")
        val code = when {
            rawCode in knownCodes -> rawCode
            json.optBoolean("timed_out") -> "COMMAND_TIMEOUT"
            knownMessageCode(json.optString("message")) != null -> knownMessageCode(json.optString("message"))!!
            json.optInt("exit_code", 0) == 127 -> "COMMAND_NOT_FOUND"
            json.optInt("exit_code", 0) != 0 -> "COMMAND_EXIT_NONZERO"
            else -> "TOOL_FAILED"
        }
        record(store, taskId, runId, call, entry(call.name, code, args, json))
    }
    fun recordException(store: WorkStore, taskId: String, runId: String, call: AgentModelClient.ToolCall, failure: Throwable) {
        val code = knownMessageCode(failure.message.orEmpty()) ?: "TOOL_INTERRUPTED"
        record(store, taskId, runId, call, entry(call.name, code, JSONObject(), null))
    }
    private fun record(store: WorkStore, taskId: String, runId: String, call: AgentModelClient.ToolCall, item: JSONObject) {
        store.update(taskId) { task ->
            val items = task.optJSONArray("diagnostics")?.objects().orEmpty()
            item.put("run_ref", WorkStore.sha256(runId)).put("at", System.currentTimeMillis())
            val retained = (items + item).takeLast(RETAINED_FAILURES)
            task.put("diagnostics", JSONArray(retained))
            val counts = task.optJSONObject("diagnostic_counts") ?: JSONObject().also { task.put("diagnostic_counts", it) }
            val key = item.getString("kind")
            counts.put(key, counts.optInt(key).coerceIn(0, Int.MAX_VALUE - 1) + 1)
            task.optJSONArray("evidence")?.objects()?.lastOrNull { it.optString("id") == call.id }
                ?.put("diagnostic_recorded", true)
        }
    }
    fun runCode(code: String?, message: String): String = code?.takeIf { it in knownCodes } ?: knownMessageCode(message).orEmpty()
    fun summaryJson(task: JSONObject): JSONObject {
        val summary = summarize(task)
        return JSONObject().put("headline", summary.headline).put("failed_tools", summary.failures)
            .put("unknown_operations", summary.unknown).put("pending_approvals", summary.approvals)
            .put("run_failure", summary.runFailure?.title.orEmpty())
            .put("recovery", summary.runFailure?.advice.orEmpty())
            .put("categories", JSONArray(summary.counts.map { (k, count) ->
                JSONObject().put("kind", k.name).put("title", k.title).put("count", count).put("recovery", k.advice)
            }))
    }
    fun summarize(task: JSONObject): Summary {
        val counts = linkedMapOf<Kind, Int>()
        val stored = task.optJSONObject("diagnostic_counts")
        Kind.entries.forEach { k -> stored?.optInt(k.name)?.takeIf { it > 0 }?.let { counts[k] = it } }
        val legacy = task.optJSONArray("evidence")?.objects().orEmpty()
            .filter { !it.optBoolean("ok") && !it.optBoolean("diagnostic_recorded") }
            .map { e -> Failure(kind(e.optString("code")), safeTool(e.optString("tool")), "", null) }
        legacy.forEach { counts[it.kind] = (counts[it.kind] ?: 0) + 1 }
        val recent = task.optJSONArray("diagnostics")?.objects().orEmpty().asReversed().map { d ->
            Failure(runCatching { Kind.valueOf(d.optString("kind")) }.getOrDefault(Kind.OTHER),
                safeTool(d.optString("tool")), d.optString("environment").takeIf { it in setOf("android", "linux") }.orEmpty(),
                (d.opt("exit_code") as? Number)?.toInt())
        } + legacy.asReversed()
        val unknown = task.optJSONArray("operations")?.objects().orEmpty().count { it.optString("state") in setOf("unknown", "waiting_input") }
        val approvals = task.optJSONArray("pending")?.objects().orEmpty().count { it.optString("state") in setOf("pending", "approved") }
        val runFailure = if (task.optString("last_error").isNotBlank() || task.optString("last_error_code").isNotBlank())
            kind(runCode(task.optString("last_error_code"), task.optString("last_error"))) else null
        return Summary(counts, recent.take(RETAINED_FAILURES), unknown, approvals, runFailure)
    }
    fun needsAttention(task: JSONObject, summary: Summary): Boolean = task.optString("state") != "completed" &&
        (summary.failures > 0 || summary.unknown > 0 || summary.approvals > 0 || summary.runFailure != null ||
            task.optString("state") in setOf("blocked", "interrupted", "corrupt", "awaiting_approval", "awaiting_input"))

    fun report(task: JSONObject): String = buildString {
        val summary = summarize(task)
        appendLine("Eta 任务诊断")
        appendLine("任务：" + task.optString("id").takeIf { it.matches(Regex("task-[a-zA-Z0-9-]{1,80}")) }.orEmpty())
        appendLine("工具失败记录：${summary.failures}；待核实：${summary.unknown}；待授权：${summary.approvals}")
        summary.runFailure?.let { appendLine("运行中断：${it.title}；${it.advice}") }
        summary.counts.forEach { (k, count) -> appendLine("${k.title}：$count") }
        summary.recent.distinctBy { it.kind to it.tool }.take(10).forEach { f ->
            appendLine("${f.tool} · ${f.kind.title}" + (if (f.environment.isBlank()) "" else " · ${f.environment}") +
                (f.exitCode?.let { " · 退出码 $it" }.orEmpty()))
            appendLine(f.kind.advice)
        }
        append("摘要不包含任务原文、命令参数、文件内容或原始错误消息。")
    }
}
