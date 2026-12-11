package io.github.mangi.eta.agent.callai

import io.github.mangi.eta.agent.model.AgentMessage
import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.model.provider.AssistantBlockKind
import io.github.mangi.eta.agent.model.provider.AssistantStopReason
import io.github.mangi.eta.agent.model.provider.ProviderClientFactory
import io.github.mangi.eta.agent.model.provider.ProviderEvent
import io.github.mangi.eta.agent.model.provider.ProviderRequest
import io.github.mangi.eta.agent.model.provider.ProviderRequestPurpose
import io.github.mangi.eta.agent.runtime.AgentRunController
import io.github.mangi.eta.data.model.CallAiSettings
import io.github.mangi.eta.data.model.CallAiTranslateMode
import io.github.mangi.eta.data.repository.RuntimeConfigRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * 面向 AI 通话场景的无工具、低延迟大模型调用客户端：
 * - 实时双向字幕翻译；
 * - AI 自动接听/防骚扰/快捷回复生成（输出小米 `CallScreenCommonBean` 兼容 JSON）。
 */
internal object CallAiHeadlessLlmClient {
    private const val TRANSLATE_TIMEOUT_MS = 8_000L
    private const val NLP_TIMEOUT_MS = 12_000L
    private const val MAX_HISTORY_TURNS = 16
    private const val SESSION_TTL_MS = 30 * 60_000L
    private const val SPLIT_CHIP_DELIMITER = "_split_"
    private const val SPLIT_MANUAL_DELIMITER = "_splitb_"

    private data class CallSession(
        val turns: ArrayDeque<Pair<String, String>> = ArrayDeque(),
        var updatedAtMs: Long = System.currentTimeMillis(),
    )

    private val sessions = ConcurrentHashMap<String, CallSession>()

    fun resetSession(callId: String?) {
        if (callId.isNullOrBlank()) {
            sessions.clear()
        } else {
            sessions.remove(callId)
        }
    }

    /**
     * 判断是否需要调用翻译以及实际目标语言。
     * `AUTO_TO_ZH` 模式下纯中文句子直接跳过，避免无谓消耗 Token 与增加字幕延迟。
     */
    fun resolveTargetLanguage(text: String, settings: CallAiSettings): String? {
        val cleaned = text.trim()
        if (cleaned.length < 2) return null
        val stats = inspectScript(cleaned)
        if (!stats.hasLettersOrCjk) return null
        return when (settings.translateMode) {
            CallAiTranslateMode.AUTO_TO_ZH -> {
                if (stats.isPredominantlyChinese) null else "简体中文"
            }
            CallAiTranslateMode.BI_ZH_EN -> {
                if (stats.isPredominantlyChinese) "English" else "简体中文"
            }
            CallAiTranslateMode.TO_TARGET -> {
                settings.translateTargetLang.trim().ifBlank { "简体中文" }
            }
        }
    }

    suspend fun translate(text: String, settings: CallAiSettings): String? {
        val targetLang = resolveTargetLanguage(text, settings) ?: return null
        val config = RuntimeConfigRepository.callAiHeadlessModelConfig(settings.translateModelId)
            ?: return null
        val systemPrompt =
            "You are a live phone-call subtitle translator. Translate the user's utterance naturally and concisely into $targetLang. " +
                "Preserve numbers, names, addresses, and intent accurately. Output ONLY the translated text without quotes, notes, or formatting."
        val messages = listOf(
            AgentMessage.system(systemPrompt),
            AgentMessage.userText(text.trim()),
        )
        val raw = runHeadlessCompletion(config, messages, TRANSLATE_TIMEOUT_MS) ?: return null
        val cleaned = cleanModelOutput(raw)
        return cleaned.takeIf { it.isNotBlank() && !it.equals(text.trim(), ignoreCase = true) }
    }

    internal enum class NlpTurnKind {
        ANTI_TRASH,
        CHIP_FOLLOW_UP,
        MANUAL_DOWNLINK,
        STANDARD,
    }

    internal data class ParsedNlpQuery(
        val kind: NlpTurnKind,
        val callerText: String,
        val userText: String,
    )

    internal fun parseNlpQuery(rawQuery: String, nlpType: String): ParsedNlpQuery {
        val splitIdx = rawQuery.indexOf(SPLIT_CHIP_DELIMITER)
        val splitBIdx = rawQuery.indexOf(SPLIT_MANUAL_DELIMITER)
        return when {
            nlpType == "anti_trash_service" -> {
                if (splitIdx >= 0) {
                    ParsedNlpQuery(
                        kind = NlpTurnKind.ANTI_TRASH,
                        callerText = rawQuery.substring(0, splitIdx).trim(),
                        userText = rawQuery.substring(splitIdx + SPLIT_CHIP_DELIMITER.length).trim(),
                    )
                } else {
                    ParsedNlpQuery(
                        kind = NlpTurnKind.ANTI_TRASH,
                        callerText = "",
                        userText = rawQuery.trim(),
                    )
                }
            }
            splitIdx >= 0 -> ParsedNlpQuery(
                kind = NlpTurnKind.CHIP_FOLLOW_UP,
                callerText = rawQuery.substring(0, splitIdx).trim(),
                userText = rawQuery.substring(splitIdx + SPLIT_CHIP_DELIMITER.length).trim(),
            )
            splitBIdx >= 0 -> ParsedNlpQuery(
                kind = NlpTurnKind.MANUAL_DOWNLINK,
                callerText = rawQuery.substring(0, splitBIdx).trim(),
                userText = rawQuery.substring(splitBIdx + SPLIT_MANUAL_DELIMITER.length).trim(),
            )
            else -> ParsedNlpQuery(
                kind = NlpTurnKind.STANDARD,
                callerText = rawQuery.trim(),
                userText = "",
            )
        }
    }

    internal fun buildAntiTrashPassJson(): String = JSONObject()
        .put("types", "AntiTrashService")
        .put("result", false)
        .put("tip", "")
        .toString()

    suspend fun answerNlp(
        callId: String,
        query: String,
        nlpType: String,
        settings: CallAiSettings,
    ): String {
        if (nlpType.startsWith("call_screen_first") || nlpType.startsWith("call_phone")) {
            sessions.remove(callId)
        }
        pruneStaleSessions()

        val parsedQuery = parseNlpQuery(query, nlpType)
        val session = sessions.computeIfAbsent(callId) { CallSession() }
        if (parsedQuery.kind == NlpTurnKind.ANTI_TRASH) {
            appendSessionTurns(
                session = session,
                callerText = parsedQuery.callerText,
                assistantReply = parsedQuery.userText,
            )
            return buildAntiTrashPassJson()
        }

        val config = RuntimeConfigRepository.callAiHeadlessModelConfig(settings.llmModelId)
            ?: throw IllegalStateException("No Eta LLM model configured")

        val isSubtitlesMode = nlpType == "phone_subtitles"
        val isHangup = nlpType == "hangup"
        val isGreeting = nlpType.startsWith("call_screen_first") || nlpType.startsWith("call_phone")
        val isInputMode = nlpType == "in_input_mode"
        val isChipFollowUp = parsedQuery.kind == NlpTurnKind.CHIP_FOLLOW_UP
        val suppressSpokenReply = isSubtitlesMode || isChipFollowUp

        val systemPrompt = buildNlpSystemPrompt(
            nlpType = nlpType,
            isSubtitlesMode = isSubtitlesMode,
            isChipFollowUp = isChipFollowUp,
            isGreeting = isGreeting,
            persona = settings.llmPersonaPrompt,
        )
        val messages = mutableListOf<AgentMessage>(AgentMessage.system(systemPrompt))
        synchronized(session) {
            session.updatedAtMs = System.currentTimeMillis()
            for ((role, content) in session.turns) {
                messages += if (role == "assistant") {
                    AgentMessage.assistant(content)
                } else {
                    AgentMessage.userText(content)
                }
            }
        }

        val callerText = parsedQuery.callerText
        val userInstruction = when {
            isGreeting -> "对方刚接通电话（或正在开场，系统传入标识：$callerText），请生成简洁礼貌的开场白与3条常用快捷回复建议。"
            isSubtitlesMode -> "实时通话辅助分析，对方刚才说：$callerText"
            isChipFollowUp -> {
                val contextLead = callerText.ifBlank { "（尚未识别到对方新话语）" }
                "对方刚才说：$contextLead；机主已选择快捷回复并语音播报：${parsedQuery.userText}。请预测下一步 2~3 条可点击的快捷回复 candidates。"
            }
            parsedQuery.kind == NlpTurnKind.MANUAL_DOWNLINK -> {
                if (parsedQuery.userText.isNotEmpty()) {
                    "对方刚才说：$callerText（机主当前输入框草稿：${parsedQuery.userText}）"
                } else {
                    "对方刚才说：$callerText"
                }
            }
            isInputMode -> "对方刚才说：$callerText"
            isHangup -> "通话结束阶段，系统状态：$callerText"
            else -> callerText
        }
        messages += AgentMessage.userText(userInstruction)

        val raw = runHeadlessCompletion(config, messages, NLP_TIMEOUT_MS)
            ?: throw IllegalStateException("Empty LLM response")
        val beanJson = buildCallScreenBeanJson(
            rawModelText = cleanModelOutput(raw),
            query = callerText.ifBlank { query },
            nlpType = nlpType,
            isSubtitlesMode = isSubtitlesMode,
            isInputMode = isInputMode,
            isHangup = isHangup,
            isGreeting = isGreeting,
            suppressSpokenReply = suppressSpokenReply,
        )
        when {
            isChipFollowUp -> appendSessionTurns(
                session = session,
                callerText = callerText,
                assistantReply = parsedQuery.userText,
            )
            !isSubtitlesMode -> {
                val replyText = JSONObject(beanJson).optString("text").trim()
                appendSessionTurns(
                    session = session,
                    callerText = if (isGreeting) "" else callerText,
                    assistantReply = replyText,
                )
            }
        }
        if (isHangup) sessions.remove(callId)
        return beanJson
    }

    private fun appendSessionTurns(
        session: CallSession,
        callerText: String,
        assistantReply: String,
    ) {
        synchronized(session) {
            if (callerText.isNotBlank()) {
                val clipped = callerText.take(300)
                if (session.turns.lastOrNull()?.let { it.first == "user" && it.second == clipped } != true) {
                    session.turns.addLast("user" to clipped)
                }
            }
            if (assistantReply.isNotBlank()) {
                val clipped = assistantReply.take(300)
                if (session.turns.lastOrNull()?.let { it.first == "assistant" && it.second == clipped } != true) {
                    session.turns.addLast("assistant" to clipped)
                }
            }
            while (session.turns.size > MAX_HISTORY_TURNS) {
                session.turns.removeFirst()
            }
            session.updatedAtMs = System.currentTimeMillis()
        }
    }

    private suspend fun runHeadlessCompletion(
        config: AgentModelClient.ModelConfig,
        messages: List<AgentMessage>,
        timeoutMs: Long,
    ): String? = withTimeout(timeoutMs) {
        coroutineScope {
            val controller = AgentRunController()
            val work = async(Dispatchers.IO) {
                val response = ProviderClientFactory.getClient(config).complete(
                    ProviderRequest(
                        config = config,
                        messages = messages,
                        tools = emptyList(),
                        purpose = ProviderRequestPurpose.REPLY_REWRITE,
                    ),
                    controller,
                ) { event ->
                    if (event is ProviderEvent.HostedToolStarted ||
                        (event is ProviderEvent.BlockStart && event.kind == io.github.mangi.eta.agent.model.provider.AssistantBlockKind.TOOL_CALL)
                    ) {
                        throw IllegalStateException("call_ai_tool_call_rejected")
                    }
                }
                if (response.stopReason != AssistantStopReason.END_TURN &&
                    response.stopReason != AssistantStopReason.UNKNOWN
                ) {
                    return@async null
                }
                response.assistantMessage.textContent
            }
            try {
                work.await()
            } catch (cancelled: CancellationException) {
                controller.cancel()
                throw cancelled
            }
        }
    }

    private fun buildNlpSystemPrompt(
        nlpType: String,
        isSubtitlesMode: Boolean,
        isChipFollowUp: Boolean,
        isGreeting: Boolean,
        persona: String,
    ): String {
        val personaLine = persona.trim().takeIf { it.isNotEmpty() }?.let { "用户补充设定：$it\n" }.orEmpty()
        return when {
            isChipFollowUp ->
                "${personaLine}你是手机通话快捷回复辅助助手。机主已经点击发送并正在语音播报回复。只返回单行严格 JSON（不要 markdown 代码块）：\n" +
                    "{\"candidates\":[\"快捷回复1\",\"快捷回复2\",\"快捷回复3\"],\"fraud\":\"\",\"domain\":\"\"}\n" +
                    "规则：1) 结合最新对话预测接下来机主最可能点击的 2~3 条简短口语回复选项（每条不超过 14 个字）；2) 正常通话 fraud 留空 \"\"。"
            isSubtitlesMode ->
                "${personaLine}你是手机通话实时字幕助手。只返回单行严格 JSON（不要 markdown 代码块）：\n" +
                    "{\"candidates\":[\"快捷回复1\",\"快捷回复2\"],\"fraud\":\"\"}\n" +
                    "规则：1) candidates 给机主提供 2~3 条简短口语回复选项（每条不超过 14 个字）；2) 仅当明显属于诈骗/骚扰推销时，在 fraud 填写简短警示如“疑似推销”或“谨防诈骗”，正常通话留空 \"\"。"
            else ->
                "${personaLine}你是手机机主的 AI 通话代答助手（请求阶段=$nlpType）。只返回单行严格 JSON（不要 markdown 代码块）：\n" +
                    "{\"reply\":\"要通过语音说给对方的回复\",\"candidates\":[\"选项1\",\"选项2\",\"选项3\"],\"fraud\":\"\",\"domain\":\"\",\"should_hangup\":false}\n" +
                    "要求：\n" +
                    "1) reply 口语自然、礼貌简洁（通常 10~45 字，便于电话语音 TTS 朗读；如对方是快递/外卖可直接说明放门口或代收，如骚扰推销则礼貌拒绝）。\n" +
                    "2) ${if (isGreeting) "这是开场白，reply 简短表明机主目前不方便接听、由 AI 代为记录转达。" else "结合对方意图回答或追问关键信息（事由、联系方式/时间）。"}\n" +
                    "3) candidates 提供 2~3 条供机主点击的快捷回复。\n" +
                    "4) fraud 非诈骗/推销则留空 \"\"；domain 可填如 快递外卖/亲友/工作/推销；确定结束通话时 should_hangup=true。"
        }
    }

    internal fun buildCallScreenBeanJson(
        rawModelText: String,
        query: String,
        nlpType: String,
        isSubtitlesMode: Boolean,
        isInputMode: Boolean,
        isHangup: Boolean,
        isGreeting: Boolean,
        suppressSpokenReply: Boolean = isSubtitlesMode,
    ): String {
        val parsed = extractJsonObject(rawModelText)
        val reply = when {
            suppressSpokenReply -> ""
            else -> parsed?.optString("reply")?.trim().takeUnless { it.isNullOrBlank() }
                ?: if (parsed == null) rawModelText.take(120) else ""
        }
        val candidates = JSONArray().apply {
            val arr = parsed?.optJSONArray("candidates")
            if (arr != null) {
                for (i in 0 until arr.length().coerceAtMost(4)) {
                    val item = arr.optString(i).trim()
                    if (item.isNotEmpty()) put(item)
                }
            }
        }
        val fraud = parsed?.optString("fraud")?.trim().orEmpty()
        val domain = parsed?.optString("domain")?.trim().orEmpty()
        val shouldHangup = isHangup || (parsed?.optBoolean("should_hangup", false) == true)

        val beanType = when {
            shouldHangup -> "hangup"
            isSubtitlesMode -> "common_nlp"
            isInputMode -> "input_mode"
            isGreeting -> "call_phone"
            nlpType == "auto_answer" || nlpType == "call_screen_middle_first" || nlpType == "without_voice" -> "auto_answer"
            else -> "common_nlp"
        }

        return JSONObject().apply {
            put("types", beanType)
            put("text", reply)
            put("candidate", candidates)
            if (isGreeting && candidates.length() > 0) {
                put("fixed", candidates)
            } else {
                put("fixed", JSONArray())
            }
            put("fraud", fraud)
            put("recognize_domain_calling", domain)
            put("recognize_domain_called", "")
            put("screenQuery", query)
            put("callHolding", "")
            put("interrupt", 0)
            put("hit", 0)
            put("hitlist", JSONArray())
            put("timer", 5000L)
            put("stopAsrTimerV2", 0L)
            put("auto_reply_delay", 0)
            put("without_voice_time", 0L)
        }.toString()
    }

    private fun extractJsonObject(text: String): JSONObject? {
        runCatching { return JSONObject(text) }
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        if (start >= 0 && end > start) {
            return runCatching { JSONObject(text.substring(start, end + 1)) }.getOrNull()
        }
        return null
    }

    private fun cleanModelOutput(text: String): String =
        text.replace(Regex("(?s)<think>.*?</think>\\s*"), "")
            .replace(Regex("^```(?:json)?\\s*|\\s*```$"), "")
            .trim()

    private data class ScriptStats(val isPredominantlyChinese: Boolean, val hasLettersOrCjk: Boolean)

    private fun inspectScript(text: String): ScriptStats {
        var cjk = 0
        var nonCjkAlpha = 0
        for (ch in text) {
            val code = ch.code
            when {
                code in 0x4E00..0x9FFF || code in 0x3400..0x4DBF -> cjk++
                ch.isLetter() -> nonCjkAlpha++
            }
        }
        val total = cjk + nonCjkAlpha
        if (total == 0) return ScriptStats(isPredominantlyChinese = false, hasLettersOrCjk = false)
        // 纯中文且几乎无外文字母，或者汉字占比 >= 55%（允许夹杂少量缩写/人名如 "App"）视为中文语句。
        val mainlyZh = cjk > 0 && (nonCjkAlpha <= 3 || cjk.toFloat() / total.toFloat() >= 0.55f)
        return ScriptStats(isPredominantlyChinese = mainlyZh, hasLettersOrCjk = true)
    }

    private fun pruneStaleSessions() {
        val now = System.currentTimeMillis()
        sessions.entries.removeIf { now - it.value.updatedAtMs > SESSION_TTL_MS }
    }
}
