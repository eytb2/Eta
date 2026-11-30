package io.github.mangi.eta.agent.callai

import android.content.Context
import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.getOfflineTtsConfig
import io.github.mangi.eta.core.AndroidAgentLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** In-process inference: native libraries and the exact Matcha model are part of Eta's APK. */
internal object CallAiEmbeddedTts {
    private val mutex = Mutex()
    private var model: OfflineTts? = null
    private const val MODEL_DIR = "callai-tts/matcha-icefall-zh-en"

    suspend fun synthesize(context: Context, text: String, speed: Float): ByteArray = withContext(Dispatchers.IO) {
        mutex.withLock {
            currentCoroutineContext().ensureActive()
            val tts = model ?: OfflineTts(context.applicationContext.assets, getOfflineTtsConfig(
                modelDir = MODEL_DIR,
                acousticModelName = "model-steps-3.onnx",
                vocoder = "callai-tts/vocos-16khz-univ.onnx",
                lexicon = "lexicon.txt",
                ruleFsts = "$MODEL_DIR/date-zh.fst,$MODEL_DIR/number-zh.fst,$MODEL_DIR/phone-zh.fst",
                numThreads = 2,
            )).also { model = it }
            val job = currentCoroutineContext()[Job]
            // Native inference stops at a sentence callback on cancellation; partial output is discarded.
            val audio = tts.generateWithConfigAndCallback(text,
                GenerationConfig(sid = 0, speed = speed.coerceIn(0.5f, 2f)),
                CallAiTtsCallback { job?.isActive != false },
            )
            currentCoroutineContext().ensureActive()
            check(audio.samples.isNotEmpty()) { "内置 TTS 未生成音频" }
            val pcm = CallAiAudioConverter.resamplePcm16Mono(
                CallAiAudioConverter.floatMonoToPcm16(audio.samples), audio.sampleRate,
            )
            AndroidAgentLogger.info("CallAI embedded TTS model=matcha-zh-en sampleRate=${audio.sampleRate} pcmBytes=${pcm.size}")
            pcm
        }
    }

    fun releaseIfIdle() {
        if (!mutex.tryLock()) return
        try { model?.free(); model = null }
        finally { mutex.unlock() }
    }
}
