package io.github.mangi.eta.agent.tool

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class AgentPlanToolTest {
    @Test fun planRoundTripsThroughPersistedDisplayChannel() {
        val args = JSONObject("""{"explanation":"修复后验证","plan":[{"step":"定位问题","status":"completed"},{"step":"构建验证","status":"in_progress"}]}""")
        val payload = requireNotNull(AgentPlanTool.parse(args))
        assertEquals(payload, AgentToolDisplayPayload.decodePlan(AgentToolDisplayPayload.encode(payload)))
        assertEquals("completed", JSONObject(AgentPlanTool.result(args)).getJSONArray("plan").getJSONObject(0).getString("status"))
    }
    @Test fun rejectsAmbiguousAndUnboundedPlans() {
        val invalid = listOf(
            """{"plan":[]}""",
            """{"plan":[{"step":"a","status":"in_progress"},{"step":"b","status":"in_progress"}]}""",
            """{"plan":[{"step":"a","status":"pending"},{"step":"a","status":"completed"}]}""",
            """{"plan":[{"step":1,"status":"completed"}]}""",
            """{"plan":[{"step":" ","status":"completed"}]}""",
            """{"plan":[{"step":"a","status":"unknown"}]}""",
        )
        invalid.forEach { raw -> assertFalse(raw, JSONObject(AgentPlanTool.result(JSONObject(raw))).getBoolean("ok")) }
    }
}
