package io.github.mangi.eta.agent.work

import io.github.mangi.eta.agent.runtime.ipc.AgentEvent
import org.json.JSONObject

/** Shared by parent, children and compaction. Zero means unlimited; limits never invent token usage. */
internal class WorkBudget(settings: JSONObject = JSONObject(), private val clock: () -> Long = System::nanoTime) {
    private val started = clock()
    private val seconds = settings.optLong("max_seconds", 0).coerceIn(0, 7 * 24 * 3600)
    private val maxRounds = settings.optInt("max_rounds", 0).coerceIn(0, 100_000)
    private val maxTokens = settings.optLong("max_tokens", 0).coerceAtLeast(0)
    private val repeatLimit = settings.optInt("repeat_limit", 4).coerceIn(0, 100)
    private var stopReason: String? = null
    private var rounds = 0
    private var lastCall = ""
    private var repeated = 0
    private val usage = mutableMapOf<String, Long>()
    private fun stop(message: String): Nothing { stopReason = message; error(message) }
    @Synchronized fun check() {
        stopReason?.let { error(it) }
        if (seconds > 0 && (clock() - started) / 1_000_000_000L >= seconds) stop("TASK_TIME_BUDGET：达到任务时长预算，请调整预算后继续")
        if (maxTokens > 0 && usage.values.sum() >= maxTokens) stop("TASK_TOKEN_BUDGET：达到已报告 Token 预算，请调整预算后继续")
    }
    @Synchronized fun round() { check(); rounds++; if (maxRounds > 0 && rounds > maxRounds) stop("TASK_ROUND_BUDGET：达到模型请求预算") }
    @Synchronized fun event(source: String, event: AgentEvent) {
        when (event) {
            is AgentEvent.RoundStarted -> round()
            is AgentEvent.ContextCompaction -> {
                if (event.phase == AgentEvent.ContextCompaction.PHASE_STARTED) round()
                val reported = event.usage
                if (reported != null && (reported.inputTokens != null || reported.outputTokens != null)) {
                    val key = "$source:compaction:${event.operationId}"
                    usage[key] = maxOf(usage[key] ?: 0, (reported.inputTokens?.toLong() ?: 0) + (reported.outputTokens?.toLong() ?: 0))
                }
            }
            is AgentEvent.UsageReceived -> {
                val input = event.usage.inputTokens
                val output = event.usage.outputTokens
                if (input != null || output != null) usage["$source:${event.usage.requestKind.orEmpty()}"] = maxOf(usage["$source:${event.usage.requestKind.orEmpty()}"] ?: 0, (input?.toLong() ?: 0) + (output?.toLong() ?: 0))
            }
            else -> Unit
        }
    }
    @Synchronized fun tool(name: String, args: String, result: String) {
        // A bounded wait on a still-running job is useful waiting, even if its log is unchanged.
        // Keep time/token/request budgets in force and retain repeat detection for fast polling.
        val waiting = runCatching {
            val input = JSONObject(args)
            val output = JSONObject(result)
            name == "terminal_job" && input.optString("action") == "wait" &&
                input.optLong("wait_ms", 30_000) >= 1_000 && output.optBoolean("ok") &&
                output.optBoolean("running") && output.optBoolean("wait_timed_out") &&
                input.optString("job_id").isNotBlank() && input.optString("job_id") == output.optString("job_id")
        }.getOrDefault(false)
        if (waiting) {
            lastCall = ""
            repeated = 0
            return
        }
        fun stable(raw: String): String {
            fun strip(value: Any?): Any? = when (value) {
                is JSONObject -> JSONObject().also { copy -> value.keys().forEach { key ->
                    if (key !in setOf("observation_id", "timestamp", "created_at", "run_id", "evidence_id", "duration_ms", "elapsed_ms", "tool_call_id")) copy.put(key, strip(value.opt(key)))
                } }
                is org.json.JSONArray -> org.json.JSONArray().also { copy -> for (i in 0 until value.length()) copy.put(strip(value.opt(i))) }
                else -> value
            }
            return runCatching { WorkSession.canonical(strip(JSONObject(raw))) }.getOrDefault(raw)
        }
        val fingerprint = WorkStore.sha256("$name\u0000${stable(args)}\u0000${stable(result)}")
        repeated = if (fingerprint == lastCall) repeated + 1 else 1
        lastCall = fingerprint
        if (repeatLimit > 0 && repeated >= repeatLimit) stop("TASK_NO_PROGRESS：连续 $repeated 次相同调用与结果，已暂停；请调整方案或预算后继续")
    }
    @Synchronized fun snapshot() = JSONObject().put("model_requests", rounds).put("reported_tokens", usage.values.sum())
        .put("usage_complete", false).put("elapsed_seconds", (clock() - started) / 1_000_000_000L)
}
