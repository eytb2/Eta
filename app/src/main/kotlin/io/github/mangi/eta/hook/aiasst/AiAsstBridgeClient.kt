package io.github.mangi.eta.hook.aiasst

import android.content.Context
import android.os.SystemClock
import io.github.mangi.eta.agent.callai.CallAiBridgeProvider
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Message
import android.os.Messenger
import android.os.ParcelFileDescriptor
import io.github.mangi.eta.agent.callai.CallAiServiceBackend
import io.github.mangi.eta.agent.runtime.ipc.AgentRuntimeConnection
import io.github.mangi.eta.agent.runtime.ipc.AgentRuntimeWire
import io.github.mangi.eta.core.ModuleLogger
import io.github.mangi.eta.core.safeLogType
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * 运行于 `com.xiaomi.aiasst.service` 进程内的 Eta Call-AI 跨进程客户端。
 *
 * 优先使用同步 ContentProvider Binder；旧版本缺少 Provider 时才使用 [AgentRuntimeConnection]。大块 PCM 通过
 * 只读 [ParcelFileDescriptor] 零拷贝或缓存文件描述符传输，避免占用 1MB Binder 缓冲区。
 */
internal object AiAsstBridgeClient {
    private const val CACHE_DIR_NAME = "eta-callai-pcm"
    private const val ASR_PARTIAL_TIMEOUT_MS = 8_000L
    private const val ASR_FINAL_TIMEOUT_MS = 24_000L
    private const val NLP_TIMEOUT_MS = 15_000L
    private const val TTS_TIMEOUT_MS = 20_000L

    private val replyThread by lazy {
        HandlerThread("Eta-AiAsstReply").apply { start() }
    }

    sealed interface AsrOutcome {
        data class Success(
            val originalText: String,
            val translatedText: String,
            val displayText: String,
        ) : AsrOutcome

        data class Fallback(val reason: String, val allowStock: Boolean) : AsrOutcome
    }

    sealed interface NlpOutcome {
        data class Success(val beanJson: String) : NlpOutcome
        data class Fallback(val reason: String, val allowStock: Boolean) : NlpOutcome
    }

    sealed interface TtsOutcome {
        data class Success(val pcm16kMono: ByteArray, val source: String) : TtsOutcome
        data class Fallback(val reason: String, val allowStock: Boolean) : TtsOutcome
    }

    fun recognizePcm(
        context: Context,
        logger: ModuleLogger,
        callId: String,
        direction: String,
        pcm16kMono: ByteArray,
        isPartial: Boolean,
        translate: Boolean,
        languageHint: String = "",
    ): AsrOutcome {
        var tempFile: File? = null
        var pfd: ParcelFileDescriptor? = null
        return try {
            val cacheDir = File(context.cacheDir, CACHE_DIR_NAME).apply {
                if (!isDirectory) mkdirs()
            }
            cleanupOldCache(cacheDir)
            tempFile = File(cacheDir, "asr_${UUID.randomUUID()}.pcm")
            FileOutputStream(tempFile).use { it.write(pcm16kMono) }
            pfd = ParcelFileDescriptor.open(tempFile, ParcelFileDescriptor.MODE_READ_ONLY)

            val request = Bundle().apply {
                putString(CallAiServiceBackend.KEY_OP, CallAiServiceBackend.OP_ASR)
                putString(CallAiServiceBackend.KEY_CALL_ID, callId)
                putString(CallAiServiceBackend.KEY_DIRECTION, direction)
                putBoolean(CallAiServiceBackend.KEY_IS_PARTIAL, isPartial)
                putBoolean(CallAiServiceBackend.KEY_TRANSLATE, translate)
                putString(CallAiServiceBackend.KEY_LANGUAGE_HINT, languageHint)
                putParcelable(CallAiServiceBackend.KEY_PCM_PFD, pfd)
            }
            val timeoutMs = if (isPartial) ASR_PARTIAL_TIMEOUT_MS else ASR_FINAL_TIMEOUT_MS
            val resp = callService(context, logger, request, timeoutMs)
                ?: return AsrOutcome.Fallback("ipc_timeout_or_unavailable", allowStock = true)
            if (resp.getBoolean(CallAiServiceBackend.KEY_OK, false)) {
                AsrOutcome.Success(
                    originalText = resp.getString(CallAiServiceBackend.KEY_ORIGINAL_TEXT).orEmpty(),
                    translatedText = resp.getString(CallAiServiceBackend.KEY_TRANSLATED_TEXT).orEmpty(),
                    displayText = resp.getString(CallAiServiceBackend.KEY_DISPLAY_TEXT).orEmpty(),
                )
            } else {
                AsrOutcome.Fallback(
                    reason = resp.getString(CallAiServiceBackend.KEY_ERROR).orEmpty(),
                    allowStock = resp.getBoolean(CallAiServiceBackend.KEY_FALLBACK_STOCK, true),
                )
            }
        } catch (throwable: Throwable) {
            logger.warn("CallAI ASR RPC failed: type=${throwable.safeLogType()}")
            AsrOutcome.Fallback(throwable.message ?: throwable.safeLogType(), allowStock = true)
        } finally {
            runCatching { pfd?.close() }
            runCatching { tempFile?.delete() }
        }
    }

    fun answerNlp(
        context: Context,
        logger: ModuleLogger,
        callId: String,
        query: String,
        nlpType: String,
    ): NlpOutcome {
        val request = Bundle().apply {
            putString(CallAiServiceBackend.KEY_OP, CallAiServiceBackend.OP_NLP)
            putString(CallAiServiceBackend.KEY_CALL_ID, callId)
            putString(CallAiServiceBackend.KEY_QUERY, query)
            putString(CallAiServiceBackend.KEY_NLP_TYPE, nlpType)
        }
        val resp = callService(context, logger, request, NLP_TIMEOUT_MS)
            ?: return NlpOutcome.Fallback("ipc_timeout_or_unavailable", allowStock = true)
        return if (resp.getBoolean(CallAiServiceBackend.KEY_OK, false)) {
            val json = resp.getString(CallAiServiceBackend.KEY_NLP_JSON).orEmpty()
            if (json.isNotBlank()) {
                NlpOutcome.Success(json)
            } else {
                NlpOutcome.Fallback("empty_nlp_json", allowStock = true)
            }
        } else {
            NlpOutcome.Fallback(
                reason = resp.getString(CallAiServiceBackend.KEY_ERROR).orEmpty(),
                allowStock = resp.getBoolean(CallAiServiceBackend.KEY_FALLBACK_STOCK, true),
            )
        }
    }

    fun synthesizeTts(
        context: Context,
        logger: ModuleLogger,
        text: String,
    ): TtsOutcome {
        val request = Bundle().apply {
            putString(CallAiServiceBackend.KEY_OP, CallAiServiceBackend.OP_TTS)
            putString(CallAiServiceBackend.KEY_TTS_TEXT, text)
        }
        val resp = callService(context, logger, request, TTS_TIMEOUT_MS)
            ?: return TtsOutcome.Fallback("ipc_timeout_or_unavailable", allowStock = true)

        val pfd = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            resp.getParcelable(CallAiServiceBackend.KEY_PCM_PFD, ParcelFileDescriptor::class.java)
        } else {
            @Suppress("DEPRECATION")
            resp.getParcelable(CallAiServiceBackend.KEY_PCM_PFD)
        }
        return try {
            if (resp.getBoolean(CallAiServiceBackend.KEY_OK, false) && pfd != null) {
                val pcm = ParcelFileDescriptor.AutoCloseInputStream(pfd).use { it.readBytes() }
                if (pcm.isNotEmpty()) {
                    TtsOutcome.Success(pcm, resp.getString(CallAiServiceBackend.KEY_TTS_SOURCE).orEmpty())
                } else {
                    TtsOutcome.Fallback("empty_tts_pcm", allowStock = true)
                }
            } else {
                TtsOutcome.Fallback(
                    reason = resp.getString(CallAiServiceBackend.KEY_ERROR).orEmpty(),
                    allowStock = resp.getBoolean(CallAiServiceBackend.KEY_FALLBACK_STOCK, true),
                )
            }
        } finally {
            runCatching { pfd?.close() }
        }
    }

    fun resetSession(context: Context, logger: ModuleLogger, callId: String) {
        val request = Bundle().apply {
            putString(CallAiServiceBackend.KEY_OP, CallAiServiceBackend.OP_RESET)
            putString(CallAiServiceBackend.KEY_CALL_ID, callId)
        }
        callService(context, logger, request, 3_000L)
    }

    private fun callService(
        context: Context,
        logger: ModuleLogger,
        requestBundle: Bundle,
        timeoutMs: Long,
    ): Bundle? {
        val requestId = UUID.randomUUID().toString()
        requestBundle.putString(CallAiServiceBackend.KEY_REQUEST_ID, requestId)

        val startedAt = SystemClock.elapsedRealtime()
        val op = requestBundle.getString(CallAiServiceBackend.KEY_OP).orEmpty()
        try {
            val response = context.contentResolver.call(
                CallAiBridgeProvider.uri(), CallAiBridgeProvider.METHOD_CALL, null, requestBundle,
            )
            if (response != null) {
                // Backend failures are authoritative: never replay a potentially completed operation.
                logger.info("CallAI provider op=$op ok=${response.getBoolean(CallAiServiceBackend.KEY_OK)} elapsedMs=${SystemClock.elapsedRealtime() - startedAt}")
                return response
            }
            logger.warn("CallAI provider missing response op=$op; trying legacy Messenger")
        } catch (error: SecurityException) {
            logger.warn("CallAI provider rejected op=$op: type=${error.safeLogType()}")
            return CallAiServiceBackend.failureBundle(true, "provider_permission_denied")
        } catch (error: IllegalArgumentException) {
            // A legacy Eta APK has no registered provider. This is the only safe replay case.
            logger.warn("CallAI provider unavailable op=$op: type=${error.safeLogType()}; trying legacy Messenger")
        } catch (error: Exception) {
            logger.warn("CallAI provider failed op=$op: type=${error.safeLogType()}")
            return CallAiServiceBackend.failureBundle(true, "provider_transport_failed:${error.safeLogType()}")
        }
        return callLegacyService(context, logger, requestBundle, timeoutMs, requestId)
    }

    private fun callLegacyService(
        context: Context, logger: ModuleLogger, requestBundle: Bundle, timeoutMs: Long, requestId: String,
    ): Bundle? {
        val latch = CountDownLatch(1)
        val resultRef = AtomicReference<Bundle?>()
        val replyMessenger = Messenger(
            object : Handler(replyThread.looper) {
                override fun handleMessage(msg: Message) {
                    if (msg.what != AgentRuntimeWire.MSG_CALL_AI_RESPONSE) return
                    val data = msg.data ?: return
                    if (data.getString(CallAiServiceBackend.KEY_REQUEST_ID) == requestId) {
                        resultRef.set(data)
                        latch.countDown()
                    }
                }
            }
        )

        val lease = AgentRuntimeConnection.acquire(context, logger) ?: return null
        val deathRecipient = IBinder.DeathRecipient {
            latch.countDown()
        }
        return try {
            lease.binder.linkToDeath(deathRecipient, 0)
            val message = Message.obtain(null, AgentRuntimeWire.MSG_CALL_AI_REQUEST).apply {
                replyTo = replyMessenger
                data = requestBundle
            }
            lease.messenger.send(message)
            if (!latch.await(timeoutMs, TimeUnit.MILLISECONDS)) {
                logger.warn("CallAI legacy IPC timed out op=${requestBundle.getString(CallAiServiceBackend.KEY_OP)}")
            }
            resultRef.get()
        } catch (interrupted: InterruptedException) {
            Thread.currentThread().interrupt()
            null
        } catch (throwable: Throwable) {
            logger.warn("CallAI IPC error: type=${throwable.safeLogType()}")
            null
        } finally {
            runCatching { lease.binder.unlinkToDeath(deathRecipient, 0) }
            lease.close()
        }
    }

    private fun cleanupOldCache(dir: File) {
        val cutoff = System.currentTimeMillis() - 120_000L
        dir.listFiles()?.forEach { file ->
            if (file.lastModified() < cutoff) runCatching { file.delete() }
        }
    }
}
