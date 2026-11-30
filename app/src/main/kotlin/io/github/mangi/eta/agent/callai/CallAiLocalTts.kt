package io.github.mangi.eta.agent.callai

import android.content.ContextWrapper
import android.content.Intent
import android.content.ServiceConnection
import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import io.github.mangi.eta.core.AndroidAgentLogger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.File
import java.util.Locale
import java.util.UUID

/** Uses an explicitly selected offline engine; never switches to the system default engine. */
internal object CallAiLocalTts {
    const val SHERPA_ENGINE = "com.k2fsa.sherpa.onnx.tts.engine"

    /** Android may fall back to its default TTS service when binding the requested engine fails. */
    internal class EngineOnlyContext(base: Context, private val enginePackage: String) : ContextWrapper(base) {
        override fun getApplicationContext(): Context = this
        override fun bindService(service: Intent, connection: ServiceConnection, flags: Int): Boolean {
            if ((service.`package` ?: service.component?.packageName) != enginePackage) return false
            return super.bindService(service, connection, flags)
        }
    }

    internal fun chooseVoice(voices: Collection<Voice>, requested: String, locale: Locale, defaultName: String?): Voice? {
        val offline = voices.filter { !it.isNetworkConnectionRequired &&
            !it.features.orEmpty().contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) }
        if (requested.isNotBlank()) return offline.firstOrNull { it.name == requested }
        return offline.sortedWith(compareByDescending<Voice> { it.locale.language == locale.language }
            .thenByDescending { it.locale.country == locale.country }
            .thenByDescending { it.name == defaultName }
            .thenBy { it.latency }.thenBy { it.name }).firstOrNull()
    }

    suspend fun synthesize(context: Context, text: String, enginePackage: String, voiceName: String, speed: Float): ByteArray =
        withContext(Dispatchers.IO) {
            require(enginePackage.isNotBlank()) { "未选择本地 TTS 引擎" }
            require(text.length <= TextToSpeech.getMaxSpeechInputLength()) { "本地 TTS 文本过长" }
            // TextToSpeech otherwise silently falls back to another installed engine.
            context.packageManager.getApplicationInfo(enginePackage, 0)
            val file = File.createTempFile("callai-local-", ".wav", context.cacheDir)
            var engine: TextToSpeech? = null
            try {
                withTimeout(15_000) {
                    val ready = CompletableDeferred<Int>()
                    withContext(Dispatchers.Main.immediate) {
                        engine = TextToSpeech(EngineOnlyContext(context.applicationContext, enginePackage), { ready.complete(it) }, enginePackage)
                    }
                    check(ready.await() == TextToSpeech.SUCCESS) { "本地 TTS 引擎初始化失败" }
                    val tts = checkNotNull(engine)
                    val voice = chooseVoice(tts.voices.orEmpty(), voiceName, Locale.getDefault(), tts.defaultVoice?.name)
                        ?: error("未找到已安装的离线音色，请打开引擎应用配置模型和音色")
                    check(tts.setVoice(voice) == TextToSpeech.SUCCESS) { "离线音色加载失败" }
                    check(tts.setSpeechRate(speed.coerceIn(0.5f, 2f)) == TextToSpeech.SUCCESS) { "离线语速设置失败" }
                    val done = CompletableDeferred<Unit>()
                    val id = UUID.randomUUID().toString()
                    tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) { }
                        override fun onDone(utteranceId: String?) { if (utteranceId == id) done.complete(Unit) }
                        @Deprecated("Framework callback")
                        override fun onError(utteranceId: String?) { if (utteranceId == id) done.completeExceptionally(IllegalStateException("本地 TTS 合成失败")) }
                        override fun onError(utteranceId: String?, errorCode: Int) { if (utteranceId == id) done.completeExceptionally(IllegalStateException("本地 TTS 合成失败，错误码 $errorCode")) }
                        override fun onStop(utteranceId: String?, interrupted: Boolean) { if (utteranceId == id) done.cancel() }
                    })
                    check(tts.synthesizeToFile(text, Bundle(), file, id) == TextToSpeech.SUCCESS) { "本地 TTS 请求未接受" }
                    done.await()
                    val pcm = CallAiAudioConverter.decodeAudioToPcm16Mono16k(file.readBytes(), "audio/wav")
                        ?: error("本地 TTS 音频格式无效")
                    check(pcm.isNotEmpty()) { "本地 TTS 未生成音频" }
                    AndroidAgentLogger.info("CallAI local TTS engine=$enginePackage voice=${voice.name} offline=true pcmBytes=${pcm.size}")
                    pcm
                }
            } finally {
                withContext(NonCancellable + Dispatchers.Main.immediate) {
                    runCatching { engine?.stop() }
                    runCatching { engine?.shutdown() }
                }
                file.delete()
            }
        }
}
