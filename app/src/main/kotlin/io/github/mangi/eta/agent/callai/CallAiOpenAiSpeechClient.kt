package io.github.mangi.eta.agent.callai

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response
import java.io.IOException
import android.util.Base64
import io.github.mangi.eta.agent.model.provider.AgentHttpClient
import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.model.provider.ProviderRequestHeaders
import io.github.mangi.eta.agent.model.provider.ProviderUrls
import okhttp3.Headers
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * OpenAI 兼容语音网关客户端（支持 HTTPS 与局域网 HTTP，例如 newapi / oneapi / vLLM / Faster-Whisper）。
 */
internal object CallAiOpenAiSpeechClient {
    private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    private val WAV_MEDIA_TYPE = "audio/wav".toMediaType()

    private val speechHttpClient by lazy {
        AgentHttpClient.client.newBuilder()
            .connectTimeout(6_000, TimeUnit.MILLISECONDS)
            .readTimeout(16_000, TimeUnit.MILLISECONDS)
            .writeTimeout(12_000, TimeUnit.MILLISECONDS)
            .callTimeout(20_000, TimeUnit.MILLISECONDS)
            .build()
    }

    suspend fun transcribeOpenAi(
        config: AgentModelClient.ModelConfig,
        pcm16kMono: ByteArray,
        languageHint: String,
    ): String {
        val wavBytes = CallAiAudioConverter.pcm16MonoToWav(pcm16kMono)
        val url = "${ProviderUrls.normalizeBaseUrl(config.baseUrl)}/audio/transcriptions"
        val multipart = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("file", "call.wav", wavBytes.toRequestBody(WAV_MEDIA_TYPE))
            .addFormDataPart("model", config.model)
            .addFormDataPart("response_format", "json")
            .apply {
                val lang = languageHint.trim()
                if (lang.isNotEmpty()) {
                    addFormDataPart("language", lang)
                }
            }
            .build()

        val request = Request.Builder()
            .url(url)
            .headers(buildHeaders(config))
            .post(multipart)
            .build()

        return perform(request) { response ->
            val raw = response.body.string()
            if (!response.isSuccessful) {
                throw IllegalStateException("STT HTTP ${response.code}: ${raw.take(200)}")
            }
            return@perform parseTranscriptionResponse(raw)
        }
    }

    suspend fun transcribeAudioChat(
        config: AgentModelClient.ModelConfig,
        pcm16kMono: ByteArray,
        languageHint: String,
    ): String {
        val wavBytes = CallAiAudioConverter.pcm16MonoToWav(pcm16kMono)
        val base64Wav = Base64.encodeToString(wavBytes, Base64.NO_WRAP)
        val url = ProviderUrls.openAiChatCompletionsUrl(config.baseUrl)
        val langNote = languageHint.trim().takeIf { it.isNotEmpty() }
            ?.let { " Language hint: $it." }.orEmpty()
        val payload = JSONObject().apply {
            put("model", config.model)
            put("stream", false)
            put("temperature", 0.0)
            put("messages", JSONArray().apply {
                put(JSONObject().apply {
                    put("role", "system")
                    put(
                        "content",
                        "You are an accurate speech-to-text transcriber. Output ONLY the exact spoken transcript with punctuation, without explanations or quotes.$langNote",
                    )
                })
                put(JSONObject().apply {
                    put("role", "user")
                    put("content", JSONArray().apply {
                        put(JSONObject().apply {
                            put("type", "input_audio")
                            put("input_audio", JSONObject().apply {
                                put("data", base64Wav)
                                put("format", "wav")
                            })
                        })
                    })
                })
            })
        }
        val request = Request.Builder()
            .url(url)
            .headers(buildHeaders(config))
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        return perform(request) { response ->
            val raw = response.body.string()
            if (!response.isSuccessful) {
                throw IllegalStateException("AudioChat STT HTTP ${response.code}: ${raw.take(200)}")
            }
            val json = runCatching { JSONObject(raw) }.getOrNull()
                ?: throw IllegalStateException("Invalid AudioChat JSON")
            val content = json.optJSONArray("choices")
                ?.optJSONObject(0)
                ?.optJSONObject("message")
                ?.optString("content")
                ?.trim()
                .orEmpty()
            return@perform stripThinkingTags(content)
        }
    }

    suspend fun synthesizeOpenAi(
        config: AgentModelClient.ModelConfig,
        text: String,
        voice: String,
        speed: Float,
    ): ByteArray {
        val formats = listOf("wav", "mp3")
        var lastError: Throwable? = null
        for ((idx, fmt) in formats.withIndex()) {
            try {
                return requestSpeechBytes(config, text, voice, speed, fmt)
            } catch (e: HttpStatusException) {
                lastError = e
                // 某些网关仅支持 mp3/pcm 而对 wav 返回 400/422，允许尝试下一个常用格式。
                if (e.code !in 400..499 || idx == formats.lastIndex) throw e
            }
        }
        throw (lastError ?: IllegalStateException("TTS synthesis failed"))
    }

    private suspend fun requestSpeechBytes(
        config: AgentModelClient.ModelConfig,
        text: String,
        voice: String,
        speed: Float,
        responseFormat: String,
    ): ByteArray {
        val url = "${ProviderUrls.normalizeBaseUrl(config.baseUrl)}/audio/speech"
        val body = JSONObject().apply {
            put("model", config.model)
            put("input", text)
            put("voice", voice.ifBlank { "alloy" })
            put("response_format", responseFormat)
            put("speed", speed.coerceIn(0.25f, 4.0f).toDouble())
        }
        val request = Request.Builder()
            .url(url)
            .headers(buildHeaders(config))
            .post(body.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        return perform(request) { response ->
            if (!response.isSuccessful) {
                val errBody = response.peekBody(512).string()
                throw HttpStatusException(response.code, "TTS HTTP ${response.code}: $errBody")
            }
            val contentType = response.header("Content-Type")
            val rawAudio = response.body.bytes()
            if (rawAudio.isEmpty()) throw IllegalStateException("TTS empty audio payload")
            return@perform CallAiAudioConverter.decodeAudioToPcm16Mono16k(rawAudio, contentType)
                ?: throw IllegalStateException("TTS unsupported audio decode ($contentType)")
        }
    }

    /** Cancellation closes both the request and any response body still being read. */
    private suspend fun <T> perform(request: Request, consume: (Response) -> T): T =
        suspendCancellableCoroutine { continuation ->
            val call = speechHttpClient.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, error: IOException) {
                    continuation.resumeWithException(error)
                }
                override fun onResponse(call: Call, response: Response) {
                    try { continuation.resume(response.use(consume)) }
                    catch (error: Exception) { continuation.resumeWithException(error) }
                }
            })
        }

    private fun buildHeaders(config: AgentModelClient.ModelConfig): Headers {
        val builder = Headers.Builder()
        ProviderRequestHeaders.mergeInto(
            builder = builder,
            baseUrl = config.baseUrl,
            customHeaders = config.customHeaders,
            authMode = config.authMode,
            model = config.model,
        )
        if (config.apiKey.isNotBlank()) {
            builder.set("Authorization", "Bearer ${config.apiKey}")
        }
        return builder.build()
    }

    private fun parseTranscriptionResponse(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        val json = runCatching { JSONObject(trimmed) }.getOrNull()
        val text = (json?.optString("text") ?: trimmed).trim()
        return stripThinkingTags(text)
    }

    private fun stripThinkingTags(text: String): String =
        text.replace(Regex("(?s)<think>.*?</think>\\s*"), "").trim()

    private class HttpStatusException(val code: Int, message: String) : IllegalStateException(message)
}
