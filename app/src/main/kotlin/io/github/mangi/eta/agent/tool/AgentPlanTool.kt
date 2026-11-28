package io.github.mangi.eta.agent.tool

import kotlinx.serialization.Serializable
import org.json.JSONArray
import org.json.JSONObject

@Serializable
internal data class AgentPlanPayload(val explanation: String = "", val plan: List<AgentPlanStep> = emptyList())

@Serializable
internal data class AgentPlanStep(val step: String, val status: String)

/** Each update is a full snapshot, retained by the existing tool message persistence. */
internal object AgentPlanTool {
    const val NAME = "update_plan"
    private val statuses = setOf("pending", "in_progress", "completed")

    fun parse(args: JSONObject): AgentPlanPayload? {
        val explanation = if (args.has("explanation")) args.opt("explanation") as? String ?: return null else ""
        if (explanation.length > 1000) return null
        val array = args.optJSONArray("plan") ?: return null
        if (array.length() !in 1..20) return null
        val steps = (0 until array.length()).map { index ->
            val item = array.optJSONObject(index) ?: return null
            val step = (item.opt("step") as? String)?.trim() ?: return null
            val status = item.opt("status") as? String ?: return null
            if (step.isBlank() || step.length > 300 || status !in statuses) return null
            AgentPlanStep(step, status)
        }
        if (steps.count { it.status == "in_progress" } > 1 || steps.map { it.step }.distinct().size != steps.size) return null
        return AgentPlanPayload(explanation.trim(), steps)
    }

    fun result(args: JSONObject): String {
        val payload = parse(args) ?: return JSONObject().put("ok", false)
            .put("code", "INVALID_ARGUMENT")
            .put("message", "plan 需要 1–20 个不重复的步骤，状态为 pending/in_progress/completed，最多一个 in_progress。")
            .toString()
        return JSONObject().put("ok", true).put("explanation", payload.explanation)
            .put("plan", JSONArray().also { array -> payload.plan.forEach { item ->
                array.put(JSONObject().put("step", item.step).put("status", item.status))
            } }).toString()
    }
}
