package io.github.mangi.eta.data.model

import kotlinx.serialization.Serializable

internal enum class CallAiAsrBackend {
    AUTO,
    OPENAI_TRANSCRIPTIONS,
    OPENAI_AUDIO_CHAT,
    ETA_SPEECH,
    STOCK,
}

internal enum class CallAiTranslateMode {
    AUTO_TO_ZH,
    BI_ZH_EN,
    TO_TARGET,
}

internal enum class CallAiTtsBackend {
    AUTO,
    OPENAI_SPEECH,
    ETA_SPEECH,
    STOCK,
    LOCAL_OFFLINE,
    EMBEDDED_MATCHA,
}

/**
 * AI 通话与来电实时转译 (`com.xiaomi.aiasst.service`) 的模型与策略配置。
 *
 * 各布尔主开关存放在 [io.github.mangi.eta.config.Prefs] 以便 Xposed 进程侧零延迟读取，
 * 具体的服务端点、模型 ID、音色和提示词配置在此处通过 Eta 进程侧加载执行。
 */
@Serializable
internal data class CallAiSettings(
    val asrBackend: CallAiAsrBackend = CallAiAsrBackend.AUTO,
    val asrModelId: String? = null,
    val asrLanguage: String = "",
    val translateMode: CallAiTranslateMode = CallAiTranslateMode.AUTO_TO_ZH,
    val translateTargetLang: String = "中文",
    val translateModelId: String? = null,
    val llmModelId: String? = null,
    val llmPersonaPrompt: String = "",
    val ttsBackend: CallAiTtsBackend = CallAiTtsBackend.AUTO,
    val ttsModelId: String? = null,
    val ttsVoice: String = "alloy",
    val ttsSpeed: Float = 1.0f,
    val localTtsEngine: String = "com.k2fsa.sherpa.onnx.tts.engine",
    val localTtsVoice: String = "",
)
