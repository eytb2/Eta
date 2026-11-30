package io.github.mangi.eta.agent.callai

import io.github.mangi.eta.data.model.CallAiSettings
import io.github.mangi.eta.data.model.CallAiTranslateMode
import io.github.mangi.eta.hook.aiasst.AiAsstHooks
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class CallAiHeadlessLlmClientTest {
    @Test
    fun `resolveTargetLanguage skips pure Chinese in AUTO_TO_ZH and translates foreign speech`() {
        val autoZh = CallAiSettings(translateMode = CallAiTranslateMode.AUTO_TO_ZH)
        assertNull(CallAiHeadlessLlmClient.resolveTargetLanguage("喂，你好，请问快递放门口可以吗？", autoZh))
        assertEquals(
            "简体中文",
            CallAiHeadlessLlmClient.resolveTargetLanguage("Hello, I am outside with your delivery.", autoZh),
        )
        assertEquals(
            "简体中文",
            CallAiHeadlessLlmClient.resolveTargetLanguage("もしもし、田中さんですか。", autoZh),
        )
    }

    @Test
    fun `resolveTargetLanguage supports bidirectional ZH and EN`() {
        val bi = CallAiSettings(translateMode = CallAiTranslateMode.BI_ZH_EN)
        assertEquals("English", CallAiHeadlessLlmClient.resolveTargetLanguage("我现在开会，十分钟后回你电话", bi))
        assertEquals("简体中文", CallAiHeadlessLlmClient.resolveTargetLanguage("Sure, talk to you later.", bi))
    }

    @Test
    fun `buildCallScreenBeanJson sets empty text for phone_subtitles so TTS does not fire`() {
        val json = CallAiHeadlessLlmClient.buildCallScreenBeanJson(
            rawModelText = """{"reply":"不该朗读","candidates":["好的","稍后回电"],"fraud":"疑似推销","should_hangup":false}""",
            query = "你好先生需要贷款吗",
            nlpType = "phone_subtitles",
            isSubtitlesMode = true,
            isInputMode = false,
            isHangup = false,
            isGreeting = false,
        )
        val obj = org.json.JSONObject(json)
        assertEquals("common_nlp", obj.getString("types"))
        assertEquals("", obj.getString("text"))
        assertEquals("疑似推销", obj.getString("fraud"))
        assertEquals(2, obj.getJSONArray("candidate").length())
    }

    @Test
    fun `buildCallScreenBeanJson maps auto_answer fields cleanly`() {
        val json = CallAiHeadlessLlmClient.buildCallScreenBeanJson(
            rawModelText = "```json\n{\"reply\":\"请放门口就好，谢谢！\",\"candidates\":[\"请放门口\",\"我马上去拿\"],\"fraud\":\"\",\"domain\":\"快递外卖\",\"should_hangup\":false}\n```",
            query = "您好，快递到了方便签收吗？",
            nlpType = "auto_answer",
            isSubtitlesMode = false,
            isInputMode = false,
            isHangup = false,
            isGreeting = false,
        )
        val obj = org.json.JSONObject(json)
        assertEquals("auto_answer", obj.getString("types"))
        assertEquals("请放门口就好，谢谢！", obj.getString("text"))
        assertEquals("快递外卖", obj.getString("recognize_domain_calling"))
    }

    @Test
    fun `parseNlpQuery separates anti_trash_service chip _split_ and manual _splitb_`() {
        val antiTrash = CallAiHeadlessLlmClient.parseNlpQuery("请问快递放哪里_split_放门口就行", "anti_trash_service")
        assertEquals(CallAiHeadlessLlmClient.NlpTurnKind.ANTI_TRASH, antiTrash.kind)
        assertEquals("请问快递放哪里", antiTrash.callerText)
        assertEquals("放门口就行", antiTrash.userText)

        val chip = CallAiHeadlessLlmClient.parseNlpQuery("现在方便签收吗_split_放前台吧", "normal")
        assertEquals(CallAiHeadlessLlmClient.NlpTurnKind.CHIP_FOLLOW_UP, chip.kind)
        assertEquals("现在方便签收吗", chip.callerText)
        assertEquals("放前台吧", chip.userText)

        val manual = CallAiHeadlessLlmClient.parseNlpQuery("喂请问是李先生吗_splitb_草稿", "in_input_mode")
        assertEquals(CallAiHeadlessLlmClient.NlpTurnKind.MANUAL_DOWNLINK, manual.kind)
        assertEquals("喂请问是李先生吗", manual.callerText)
        assertEquals("草稿", manual.userText)
    }

    @Test
    fun `answerNlp returns AntiTrashService pass payload immediately for typed reply`() = runBlocking {
        CallAiHeadlessLlmClient.resetSession("test-anti-trash")
        val json = CallAiHeadlessLlmClient.answerNlp(
            callId = "test-anti-trash",
            query = "喂您好快递到了_split_请放在保安室谢谢",
            nlpType = "anti_trash_service",
            settings = CallAiSettings(),
        )
        val obj = org.json.JSONObject(json)
        assertEquals("AntiTrashService", obj.getString("types"))
        assertFalse(obj.getBoolean("result"))
        assertEquals("", obj.getString("tip"))
        CallAiHeadlessLlmClient.resetSession("test-anti-trash")
    }

    @Test
    fun `buildCallScreenBeanJson suppresses duplicate TTS when chip follow-up refreshes candidates`() {
        val json = CallAiHeadlessLlmClient.buildCallScreenBeanJson(
            rawModelText = """{"reply":"不应再次朗读","candidates":["好的谢谢","麻烦放门口"],"fraud":"","domain":"快递外卖"}""",
            query = "现在方便签收吗",
            nlpType = "normal",
            isSubtitlesMode = false,
            isInputMode = false,
            isHangup = false,
            isGreeting = false,
            suppressSpokenReply = true,
        )
        val obj = org.json.JSONObject(json)
        assertEquals("common_nlp", obj.getString("types"))
        assertEquals("", obj.getString("text"))
        assertEquals(2, obj.getJSONArray("candidate").length())
    }

    @Test
    fun `unwrapDisplayQuery strips translated caller subtitle while preserving _split_ and _splitb_`() {
        assertEquals(
            "Where should I leave the package?",
            AiAsstHooks.unwrapDisplayQuery("Where should I leave the package?\n快递放哪里？"),
        )
        assertEquals(
            "Where should I leave the package?_split_放门口就好",
            AiAsstHooks.unwrapDisplayQuery("Where should I leave the package?\n快递放哪里？_split_放门口就好"),
        )
        assertEquals(
            "Can you sign now?_splitb_",
            AiAsstHooks.unwrapDisplayQuery("Can you sign now?\n方便现在签收吗？_splitb_"),
        )
    }
}
