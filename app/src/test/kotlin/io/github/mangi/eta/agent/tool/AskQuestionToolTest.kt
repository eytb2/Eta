package io.github.mangi.eta.agent.tool

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class AskQuestionToolTest {
    @Test fun questionsSurviveDisplayPersistenceAndUnansweredItemsAreExplicit() {
        val items = requireNotNull(AskQuestionTool.parse(JSONObject("""{"questions":[{"question":"方案？","options":["A","B"]},{"question":"范围？","options":["本地","远程"]}]}""")))
        val payload = AskQuestionPayload(items)
        assertEquals(payload, AgentToolDisplayPayload.decodeAskQuestion(AgentToolDisplayPayload.encode(payload)))
        val answer = AskQuestionTool.formatAnswer(items, listOf(setOf(1), emptySet()))
        assertTrue(answer.contains("已确认选择：B"))
        assertTrue(answer.contains("（未选择）"))
        assertTrue(AskQuestionTool.isAwaitingUser("ask_question", AskQuestionTool.pendingResult(items)))
        assertFalse(AskQuestionTool.isAwaitingUser("other", AskQuestionTool.pendingResult(items)))
    }
    @Test fun malformedOptionsNeverBecomeAnInteractiveCard() {
        listOf(
            """{"questions":[{"question":123,"options":["a","b"]}]}""",
            """{"questions":[{"question":"?","options":[null,"b"]}]}""",
            """{"questions":[{"question":"?","options":["a","a"]}]}""",
        ).forEach { assertNull(AskQuestionTool.parse(JSONObject(it))) }
    }
}
