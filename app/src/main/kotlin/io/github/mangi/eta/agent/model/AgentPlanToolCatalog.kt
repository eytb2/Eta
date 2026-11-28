package io.github.mangi.eta.agent.model

import io.github.mangi.eta.agent.tool.AgentPlanTool
import org.json.JSONArray
import org.json.JSONObject

internal object AgentPlanToolCatalog {
    fun schema(): JSONObject {
        val step = JSONObject().put("type", "object")
            .put("properties", JSONObject()
                .put("step", JSONObject().put("type", "string").put("minLength", 1).put("maxLength", 300))
                .put("status", JSONObject().put("type", "string")
                    .put("enum", JSONArray(listOf("pending", "in_progress", "completed")))))
            .put("required", JSONArray(listOf("step", "status")))
        val parameters = JSONObject().put("type", "object")
            .put("properties", JSONObject()
                .put("explanation", JSONObject().put("type", "string").put("maxLength", 1000))
                .put("plan", JSONObject().put("type", "array").put("minItems", 1).put("maxItems", 20).put("items", step)))
            .put("required", JSONArray().put("plan"))
        return AgentToolSchema.function(
            name = AgentPlanTool.NAME,
            description = "创建或更新多步骤任务的可见计划。每次提交完整计划，用 pending、in_progress、completed 标记进度，最多一个进行中步骤。" +
                "复杂任务先列计划，执行有进展或需要调整时更新；简单问答和单步操作不使用。完成状态必须有实际执行与验证依据，未完成步骤保留 pending。",
            parameters = parameters,
        )
    }
}
