package io.github.mangi.eta.agent.callai

import kotlinx.coroutines.CancellationException
import android.content.Context
import android.os.Bundle
import android.os.ParcelFileDescriptor
import io.github.mangi.eta.agent.voice.asr.recognizeSpeechFile
import io.github.mangi.eta.agent.voice.tts.synthesizeSpeech
import io.github.mangi.eta.agent.voice.audio.validateSpeechSettings
import io.github.mangi.eta.core.AndroidAgentLogger
import io.github.mangi.eta.core.safeLogType
import io.github.mangi.eta.data.model.AsrProvider
import io.github.mangi.eta.data.model.CallAiAsrBackend
import io.github.mangi.eta.data.model.CallAiSettings
import io.github.mangi.eta.data.model.CallAiTtsBackend
import io.github.mangi.eta.data.model.Model
import io.github.mangi.eta.data.model.ProviderAuthModes
import io.github.mangi.eta.data.model.ProviderTypes
import io.github.mangi.eta.data.model.TtsProvider
import io.github.mangi.eta.data.model.runtimeProviderType
import io.github.mangi.eta.data.repository.ProviderRepository
import io.github.mangi.eta.data.repository.catalog.RemoteModelFetcher
import io.github.mangi.eta.data.repository.RuntimeConfigRepository
import io.github.mangi.eta.data.repository.SpeechSettingsRepository
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * AI 通话（来电实时转译 / ASR / AI 对话 / TTS）后端统一调度器，运行于 Eta App 主进程。
 *
 * 按优先级路由到用户在 Eta 中配置的模型或内置语音服务；若未配置或执行失败，明确返回
 * `fallback_stock = true`，由 Hook 层平滑回退到小米原厂 AIVS 引擎。
 */
internal object CallAiServiceBackend {
    const val OP_ASR = "asr"
    const val OP_NLP = "nlp"
    const val OP_TTS = "tts"
    const val OP_RESET = "reset"

    const val KEY_OP = "call_ai_op"
    const val KEY_REQUEST_ID = "call_ai_request_id"
    const val KEY_OK = "call_ai_ok"
    const val KEY_FALLBACK_STOCK = "call_ai_fallback_stock"
    const val KEY_ERROR = "call_ai_error"
    const val KEY_CALL_ID = "call_ai_call_id"
    const val KEY_DIRECTION = "call_ai_direction"
    const val KEY_PCM_PFD = "call_ai_pcm_pfd"
    const val KEY_IS_PARTIAL = "call_ai_is_partial"
    const val KEY_TRANSLATE = "call_ai_translate"
    const val KEY_LANGUAGE_HINT = "call_ai_lang_hint"
    const val KEY_ORIGINAL_TEXT = "call_ai_original_text"
    const val KEY_TRANSLATED_TEXT = "call_ai_translated_text"
    const val KEY_DISPLAY_TEXT = "call_ai_display_text"
    const val KEY_QUERY = "call_ai_query"
    const val KEY_NLP_TYPE = "call_ai_nlp_type"
    const val KEY_NLP_JSON = "call_ai_nlp_json"
    const val KEY_TTS_TEXT = "call_ai_tts_text"
    const val KEY_TTS_SOURCE = "call_ai_tts_source"

    private const val TRANSFER_DIR = "callai-transfer"
    private const val STALE_TRANSFER_AGE_MS = 5 * 60_000L
    private const val REMOTE_SPEECH_CACHE_TTL_MS = 10 * 60_000L
    private val ASR_KEYWORDS = listOf("qwen3-asr", "asr", "whisper", "sensevoice", "paraformer", "funasr", "transcribe")
    private val OMNI_KEYWORDS = listOf("omni", "audio-preview", "audio")
    private val TTS_KEYWORDS = listOf("tts", "cosyvoice", "kokoro", "fish", "speech")

    private data class CachedSpeechModels(
        val models: List<Model>,
        val fetchedAtMs: Long,
    )

    private val remoteSpeechCache = ConcurrentHashMap<String, CachedSpeechModels>()

    suspend fun handle(context: Context, request: Bundle): Bundle {
        val op = request.getString(KEY_OP).orEmpty()
        val requestId = request.getString(KEY_REQUEST_ID).orEmpty()
        val pfd = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            request.getParcelable(KEY_PCM_PFD, ParcelFileDescriptor::class.java)
        } else {
            @Suppress("DEPRECATION")
            request.getParcelable(KEY_PCM_PFD)
        }

        return try {
            val result = when (op) {
                OP_ASR -> handleAsr(context, request, pfd)
                OP_NLP -> handleNlp(request)
                OP_TTS -> handleTts(context, request)
                OP_RESET -> {
                    CallAiHeadlessLlmClient.resetSession(request.getString(KEY_CALL_ID))
                    Bundle().apply { putBoolean(KEY_OK, true) }
                }
                else -> failureBundle(fallbackStock = true, error = "unknown_op:$op")
            }
            result.apply { putString(KEY_REQUEST_ID, requestId) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (throwable: Throwable) {
            AndroidAgentLogger.warn("CallAI backend op=$op failed: type=${throwable.safeLogType()}")
            failureBundle(
                fallbackStock = true,
                error = throwable.message ?: throwable.safeLogType(),
            ).apply { putString(KEY_REQUEST_ID, requestId) }
        } finally {
            runCatching { pfd?.close() }
        }
    }

    private suspend fun handleAsr(
        context: Context,
        request: Bundle,
        pfd: ParcelFileDescriptor?,
    ): Bundle {
        val settings = RuntimeConfigRepository.callAiSettings()
        if (settings.asrBackend == CallAiAsrBackend.STOCK) {
            return failureBundle(fallbackStock = true, error = "asr_backend_stock")
        }
        val pcmBytes = pfd?.use { descriptor ->
            ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { it.readBytes() }
        } ?: return failureBundle(fallbackStock = true, error = "missing_pcm")

        if (!CallAiAudioConverter.hasSpeechEnergy(pcmBytes)) {
            return Bundle().apply {
                putBoolean(KEY_OK, true)
                putBoolean(KEY_FALLBACK_STOCK, false)
                putString(KEY_ORIGINAL_TEXT, "")
                putString(KEY_TRANSLATED_TEXT, "")
                putString(KEY_DISPLAY_TEXT, "")
            }
        }

        val isPartial = request.getBoolean(KEY_IS_PARTIAL, false)
        val translateEnabled = request.getBoolean(KEY_TRANSLATE, false)
        val langHint = request.getString(KEY_LANGUAGE_HINT).orEmpty()
            .ifBlank { settings.asrLanguage }

        val originalText = transcribeWithSettings(context, settings, pcmBytes, langHint).trim()
        if (originalText.isEmpty()) {
            return Bundle().apply {
                putBoolean(KEY_OK, true)
                putBoolean(KEY_FALLBACK_STOCK, false)
                putString(KEY_ORIGINAL_TEXT, "")
                putString(KEY_TRANSLATED_TEXT, "")
                putString(KEY_DISPLAY_TEXT, "")
            }
        }

        val translatedText = if (translateEnabled && (!isPartial || originalText.length >= 6)) {
            try { CallAiHeadlessLlmClient.translate(originalText, settings)?.trim().orEmpty() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { "" }
        } else {
            ""
        }

        val displayText = if (translatedText.isNotEmpty()) {
            "$originalText\n$translatedText"
        } else {
            originalText
        }

        return Bundle().apply {
            putBoolean(KEY_OK, true)
            putBoolean(KEY_FALLBACK_STOCK, false)
            putString(KEY_ORIGINAL_TEXT, originalText)
            putString(KEY_TRANSLATED_TEXT, translatedText)
            putString(KEY_DISPLAY_TEXT, displayText)
        }
    }

    private suspend fun transcribeWithSettings(
        context: Context,
        settings: CallAiSettings,
        pcmBytes: ByteArray,
        languageHint: String,
    ): String {
        return when (settings.asrBackend) {
            CallAiAsrBackend.OPENAI_TRANSCRIPTIONS -> {
                val cfg = resolveEndpointWithRemoteDiscovery(
                    explicitModelId = settings.asrModelId,
                    preferredKeywords = ASR_KEYWORDS,
                ) ?: throw IllegalStateException("未找到可用的 OpenAI 转写模型（如 qwen3-asr / whisper）")
                CallAiOpenAiSpeechClient.transcribeOpenAi(cfg, pcmBytes, languageHint)
            }
            CallAiAsrBackend.OPENAI_AUDIO_CHAT -> {
                val cfg = resolveEndpointWithRemoteDiscovery(
                    explicitModelId = settings.asrModelId,
                    preferredKeywords = OMNI_KEYWORDS,
                ) ?: RuntimeConfigRepository.callAiHeadlessModelConfig(settings.asrModelId)
                    ?: throw IllegalStateException("未找到可用的多模态音频对话模型")
                CallAiOpenAiSpeechClient.transcribeAudioChat(cfg, pcmBytes, languageHint)
            }
            CallAiAsrBackend.ETA_SPEECH -> recognizeViaEtaSpeech(context, pcmBytes)
            CallAiAsrBackend.AUTO -> {
                val transcriptionCfg = resolveEndpointWithRemoteDiscovery(
                    explicitModelId = settings.asrModelId,
                    preferredKeywords = ASR_KEYWORDS,
                )
                if (transcriptionCfg != null) {
                    val lower = transcriptionCfg.model.lowercase()
                    return if (OMNI_KEYWORDS.any { lower.contains(it) } &&
                        ASR_KEYWORDS.none { lower.contains(it) }
                    ) {
                        CallAiOpenAiSpeechClient.transcribeAudioChat(transcriptionCfg, pcmBytes, languageHint)
                    } else {
                        CallAiOpenAiSpeechClient.transcribeOpenAi(transcriptionCfg, pcmBytes, languageHint)
                    }
                }
                val speechCfg = SpeechSettingsRepository.settings()
                if (speechCfg.recognitionEnabled) {
                    return recognizeViaEtaSpeech(context, pcmBytes)
                }
                val omniCfg = RuntimeConfigRepository.callAiEndpointModelConfig(
                    explicitModelId = null,
                    preferredKeywords = OMNI_KEYWORDS,
                )
                if (omniCfg != null) {
                    return CallAiOpenAiSpeechClient.transcribeAudioChat(omniCfg, pcmBytes, languageHint)
                }
                throw IllegalStateException("未配置通话识别模型或 Eta 语音识别")
            }
            CallAiAsrBackend.STOCK -> throw IllegalStateException("stock_selected")
        }
    }

    private suspend fun recognizeViaEtaSpeech(context: Context, pcmBytes: ByteArray): String {
        val rawConfig = SpeechSettingsRepository.settings()
        if (!rawConfig.recognitionEnabled) {
            throw IllegalStateException("Eta 语音识别未启用")
        }
        val rawSecrets = SpeechSettingsRepository.credentials(context)
        val (config, secrets) = SpeechSettingsRepository.resolveDeepSeekFallback(rawConfig, rawSecrets)
        val fileCapableConfig = when (config.asr) {
            AsrProvider.QWEN_REALTIME, AsrProvider.DOUBAO -> config.copy(asr = AsrProvider.QWEN_FLASH)
            else -> config
        }
        validateSpeechSettings(fileCapableConfig, secrets, synthesis = false)
        val wav = CallAiAudioConverter.pcm16MonoToWav(pcmBytes)
        return recognizeSpeechFile(context, fileCapableConfig, secrets, wav) { }
    }

    private suspend fun handleNlp(request: Bundle): Bundle {
        val callId = request.getString(KEY_CALL_ID).orEmpty().ifBlank { "default" }
        val query = request.getString(KEY_QUERY).orEmpty()
        val nlpType = request.getString(KEY_NLP_TYPE).orEmpty()
        val settings = RuntimeConfigRepository.callAiSettings()
        val json = CallAiHeadlessLlmClient.answerNlp(callId, query, nlpType, settings)
        return Bundle().apply {
            putBoolean(KEY_OK, true)
            putBoolean(KEY_FALLBACK_STOCK, false)
            putString(KEY_NLP_JSON, json)
        }
    }

    private suspend fun handleTts(context: Context, request: Bundle): Bundle {
        val text = request.getString(KEY_TTS_TEXT).orEmpty().trim()
        if (text.isEmpty()) return failureBundle(fallbackStock = true, error = "empty_tts_text")

        val settings = RuntimeConfigRepository.callAiSettings()
        if (settings.ttsBackend == CallAiTtsBackend.STOCK) {
            return failureBundle(fallbackStock = true, error = "tts_backend_stock")
        }

        val pcm16k = synthesizeToPcm16kMono(context, settings, text)
            ?: return failureBundle(fallbackStock = true, error = "tts_pcm_empty")
        val pfd = writePcmTransferFile(context, pcm16k)
        return Bundle().apply {
            putBoolean(KEY_OK, true)
            putBoolean(KEY_FALLBACK_STOCK, false)
            putParcelable(KEY_PCM_PFD, pfd)
            putString(KEY_TTS_SOURCE, when (settings.ttsBackend) {
                CallAiTtsBackend.EMBEDDED_MATCHA -> "embedded:matcha-zh-en"
                CallAiTtsBackend.LOCAL_OFFLINE -> "offline:${settings.localTtsEngine}"
                else -> settings.ttsBackend.name.lowercase()
            })
        }
    }

    private suspend fun synthesizeToPcm16kMono(
        context: Context,
        settings: CallAiSettings,
        text: String,
    ): ByteArray? {
        val bytes = when (settings.ttsBackend) {
            CallAiTtsBackend.OPENAI_SPEECH -> {
                val cfg = resolveEndpointWithRemoteDiscovery(
                    explicitModelId = settings.ttsModelId,
                    preferredKeywords = TTS_KEYWORDS,
                ) ?: throw IllegalStateException("未找到可用的 OpenAI TTS 模型")
                CallAiOpenAiSpeechClient.synthesizeOpenAi(cfg, text, settings.ttsVoice, settings.ttsSpeed)
            }
            CallAiTtsBackend.ETA_SPEECH -> synthesizeViaEtaSpeech(context, text)
            CallAiTtsBackend.LOCAL_OFFLINE -> CallAiLocalTts.synthesize(context, text, settings.localTtsEngine, settings.localTtsVoice, settings.ttsSpeed)
            CallAiTtsBackend.EMBEDDED_MATCHA -> CallAiEmbeddedTts.synthesize(context, text, settings.ttsSpeed)
            CallAiTtsBackend.AUTO -> {
                val openAiTtsCfg = resolveEndpointWithRemoteDiscovery(
                    explicitModelId = settings.ttsModelId,
                    preferredKeywords = TTS_KEYWORDS,
                )
                if (openAiTtsCfg != null) {
                    CallAiOpenAiSpeechClient.synthesizeOpenAi(openAiTtsCfg, text, settings.ttsVoice, settings.ttsSpeed)
                } else {
                    synthesizeViaEtaSpeech(context, text)
                }
            }
            CallAiTtsBackend.STOCK -> return null
        }
        return bytes.takeIf { it.isNotEmpty() }
    }

    private suspend fun synthesizeViaEtaSpeech(context: Context, text: String): ByteArray {
        val rawConfig = SpeechSettingsRepository.settings()
        if (rawConfig.tts == TtsProvider.NONE) {
            throw IllegalStateException("Eta 语音合成未配置")
        }
        val rawSecrets = SpeechSettingsRepository.credentials(context)
        val (config, secrets) = SpeechSettingsRepository.resolveDeepSeekFallback(rawConfig, rawSecrets)
        validateSpeechSettings(config, secrets, synthesis = true)
        val buffer = ByteArrayOutputStream()
        synthesizeSpeech(config, secrets, text) { chunk ->
            buffer.write(chunk)
        }
        val pcm24k = buffer.toByteArray()
        if (pcm24k.isEmpty()) throw IllegalStateException("Eta TTS 返回空音频")
        // Eta SpeechSynthesis 所有内建语音引擎统一输出 24kHz 单声道 16-bit PCM；通话音频轨固定要求 16kHz。
        return CallAiAudioConverter.resamplePcm16Mono(pcm24k, 24_000, CallAiAudioConverter.TARGET_SAMPLE_RATE)
    }

    private fun writePcmTransferFile(context: Context, pcmBytes: ByteArray): ParcelFileDescriptor {
        val dir = File(context.cacheDir, TRANSFER_DIR)
        if (!dir.isDirectory) dir.mkdirs()
        cleanupStaleTransfers(dir)
        val file = File(dir, "tts_${UUID.randomUUID()}.pcm")
        FileOutputStream(file).use { it.write(pcmBytes) }
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    private fun cleanupStaleTransfers(dir: File) {
        val cutoff = System.currentTimeMillis() - STALE_TRANSFER_AGE_MS
        dir.listFiles()?.forEach { file ->
            if (file.lastModified() < cutoff) runCatching { file.delete() }
        }
    }

    /**
     * 先按本地已导入模型解析；若未显式指定且本地尚未导入语音模型（因常规拉取默认过滤 ASR/TTS），
     * 则动态查询已启用 OpenAI 兼容服务商（如 `239`）的 `/models` 并短时缓存自动匹配。
     */
    private suspend fun resolveEndpointWithRemoteDiscovery(
        explicitModelId: String?,
        preferredKeywords: List<String>,
    ): io.github.mangi.eta.agent.model.provider.AgentModelClient.ModelConfig? {
        RuntimeConfigRepository.callAiEndpointModelConfig(
            explicitModelId = explicitModelId,
            preferredKeywords = preferredKeywords,
        )?.let { return it }

        if (!explicitModelId.isNullOrBlank()) return null

        val settings = ProviderRepository.settings()
        val allProviders = ProviderRepository.allProviders()
        val orderedProviders = buildList {
            settings.selectedProviderId?.let { selectedId ->
                allProviders.firstOrNull { it.id == selectedId && it.isEnabled }?.let(::add)
            }
            allProviders.filterTo(this) { it.isEnabled && it.id != settings.selectedProviderId }
        }
        val now = System.currentTimeMillis()
        for (provider in orderedProviders) {
            if (provider.authMode != ProviderAuthModes.API_KEY) continue
            if (provider.runtimeProviderType != ProviderTypes.OPENAI_COMPATIBLE) continue
            if (provider.apiKey.isBlank() && provider.isBuiltIn) continue
            val cached = remoteSpeechCache[provider.id]
            val speechModels = if (cached != null && now - cached.fetchedAtMs < REMOTE_SPEECH_CACHE_TTL_MS) {
                cached.models
            } else {
                val fetched = RemoteModelFetcher.fetchAudioCapableModels(provider).getOrNull() ?: continue
                remoteSpeechCache[provider.id] = CachedSpeechModels(fetched, now)
                fetched
            }
            for (keyword in preferredKeywords) {
                val hit = speechModels.firstOrNull { m ->
                    m.modelId.contains(keyword, ignoreCase = true) ||
                        m.displayName.contains(keyword, ignoreCase = true)
                }
                if (hit != null) {
                    return RuntimeConfigRepository.buildRuntimeConfig(provider, hit)
                }
            }
        }
        return null
    }

    internal data class ConnectivityProbe(
        val llmSummary: String,
        val asrSummary: String,
        val ttsSummary: String,
        val remoteReachable: Boolean?,
        val remoteDetail: String,
    )

    suspend fun probeConnectivity(context: Context): ConnectivityProbe {
        val settings = RuntimeConfigRepository.callAiSettings()
        val llmCfg = RuntimeConfigRepository.callAiHeadlessModelConfig(settings.llmModelId)
        val llmSummary = llmCfg?.let { "${it.providerName} / ${it.model}" } ?: "未配置主模型"
        val asrSummary = when (settings.asrBackend) {
            CallAiAsrBackend.STOCK -> "仅使用小米原厂 ASR"
            CallAiAsrBackend.ETA_SPEECH -> {
                val speechCfg = SpeechSettingsRepository.settings()
                if (speechCfg.recognitionEnabled) "Eta 内置识别 (${speechCfg.asr.name})" else "Eta 语音识别未启用"
            }
            CallAiAsrBackend.AUTO,
            CallAiAsrBackend.OPENAI_TRANSCRIPTIONS,
            CallAiAsrBackend.OPENAI_AUDIO_CHAT -> {
                val keywords = if (settings.asrBackend == CallAiAsrBackend.OPENAI_AUDIO_CHAT) OMNI_KEYWORDS else ASR_KEYWORDS
                val endpoint = runCatching {
                    resolveEndpointWithRemoteDiscovery(settings.asrModelId, keywords)
                }.getOrNull()
                if (endpoint != null) {
                    "${endpoint.providerName} / ${endpoint.model}"
                } else if (settings.asrBackend == CallAiAsrBackend.AUTO && SpeechSettingsRepository.settings().recognitionEnabled) {
                    "Eta 内置识别"
                } else {
                    "未匹配到可用的 ASR 模型"
                }
            }
        }
        val ttsSummary = when (settings.ttsBackend) {
            CallAiTtsBackend.STOCK -> "仅使用小米原厂 TTS"
            CallAiTtsBackend.LOCAL_OFFLINE -> "本机离线引擎（需安装模型，可在引擎应用中选择音色）"
            CallAiTtsBackend.EMBEDDED_MATCHA -> "Eta 内置 Matcha，中英单音色，完全在 Eta 内合成"
            CallAiTtsBackend.ETA_SPEECH -> {
                val speechCfg = SpeechSettingsRepository.settings()
                if (speechCfg.tts != TtsProvider.NONE) "Eta 内置合成 (${speechCfg.tts.name})" else "Eta TTS 未配置"
            }
            CallAiTtsBackend.AUTO, CallAiTtsBackend.OPENAI_SPEECH -> {
                val endpoint = runCatching {
                    resolveEndpointWithRemoteDiscovery(settings.ttsModelId, TTS_KEYWORDS)
                }.getOrNull()
                if (endpoint != null) {
                    "${endpoint.providerName} / ${endpoint.model}"
                } else if (settings.ttsBackend == CallAiTtsBackend.AUTO && SpeechSettingsRepository.settings().tts != TtsProvider.NONE) {
                    "Eta 内置合成"
                } else {
                    "未匹配自定义 TTS（将回退原厂）"
                }
            }
        }

        val providerSettings = ProviderRepository.settings()
        val providers = ProviderRepository.allProviders()
        val probeTarget = providerSettings.selectedProviderId?.let { id ->
            providers.firstOrNull { it.id == id && it.isEnabled }
        } ?: providers.firstOrNull { it.isEnabled }

        val (remoteReachable, remoteDetail) = if (probeTarget == null) {
            null to "无已启用的模型服务商"
        } else {
            val result = RemoteModelFetcher.fetchAudioCapableModels(probeTarget)
            if (result.isSuccess) {
                val count = result.getOrNull()?.size ?: 0
                true to "${probeTarget.name} 网络连通正常（语音模型 $count 个）"
            } else {
                val err = result.exceptionOrNull()?.message.orEmpty().ifBlank {
                    result.exceptionOrNull()?.safeLogType().orEmpty()
                }
                false to "${probeTarget.name} 访问异常：$err"
            }
        }
        return ConnectivityProbe(
            llmSummary = llmSummary,
            asrSummary = asrSummary,
            ttsSummary = ttsSummary,
            remoteReachable = remoteReachable,
            remoteDetail = remoteDetail,
        )
    }

    internal fun failureBundle(fallbackStock: Boolean, error: String): Bundle =
        Bundle().apply {
            putBoolean(KEY_OK, false)
            putBoolean(KEY_FALLBACK_STOCK, fallbackStock)
            putString(KEY_ERROR, error)
        }
}
