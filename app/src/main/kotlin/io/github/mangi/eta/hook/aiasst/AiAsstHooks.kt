package io.github.mangi.eta.hook.aiasst

import android.app.Application
import android.content.Context
import io.github.libxposed.api.XposedModule
import io.github.mangi.eta.config.Prefs
import io.github.mangi.eta.hook.support.HookInstallation
import io.github.mangi.eta.hook.support.HookRegistrar
import io.github.mangi.eta.hook.support.HookSupport
import io.github.mangi.eta.core.ModuleLogger
import io.github.mangi.eta.core.safeLogType
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.lang.reflect.Method
import java.util.UUID
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * 小米 AI 通话与实时转译 (`com.xiaomi.aiasst.service`) 模块 Hook。
 *
 * 保留小米原厂系统签名的 Telephony 音频采集 (`AudioRecord(VOICE_CALL)`)、立体声 RX/TX 分轨、
 * 以及上行注入 (`AudioTrack(TYPE_TELEPHONY, flags=0x80000000)`)，将可编程的云端 AI 环节：
 * 1. 下行/上行 ASR 识别 (`EngineImpl.postEvent / postData`)
 * 2. 实时双语转译（显示 `原文\n译文`）
 * 3. AI 通话对话与防骚扰分析 (`NlpManager.doNlp`)
 * 4. 语音合成播报 (`TtsManager.doTts`)
 * 优先路由至用户在 Eta 中配置的自有模型或语音服务，失败或关闭时平滑回退原厂 AIVS。
 */
internal object AiAsstHooks {
    private const val PROCESS_MANAGE_CLASS = "com.xiaomi.aiasst.service.aicall.process.ProcessManage"
    private const val DOWNLINK_ASR_CLASS = "com.xiaomi.aiasst.service.aicall.process.asr.DownLinkAsrManager"
    private const val UPLINK_ASR_CLASS = "com.xiaomi.aiasst.service.aicall.process.asr.UpLinkAsrManager"
    private const val ASR_MANAGER_CLASS = "com.xiaomi.aiasst.service.aicall.process.asr.AsrManager"
    private const val NLP_MANAGER_CLASS = "com.xiaomi.aiasst.service.aicall.process.nlp.NlpManager"
    private const val TTS_MANAGER_CLASS = "com.xiaomi.aiasst.service.aicall.process.tts.TtsManager"
    private const val ENGINE_BASE_CLASS = "com.xiaomi.ai.android.core.Engine"
    private const val ENGINE_IMPL_CLASS = "com.xiaomi.ai.android.core.e"
    private const val EVENT_CLASS = "com.xiaomi.ai.api.common.Event"

    private const val EVENT_ASR_RECOGNIZE = "SpeechRecognizer.Recognize"
    private const val EVENT_ASR_STREAM_FINISHED = "SpeechRecognizer.RecognizeStreamFinished"
    private const val PARTIAL_INTERVAL_MS = 1_350L
    private const val PARTIAL_MIN_DELTA_BYTES = 16_000 // 0.5s @ 16kHz 16-bit mono
    private const val MAX_UTTERANCE_PCM_BYTES = 1_920_000 // 60s @ 16kHz 16-bit mono
    private const val STOCK_REPLAY_CHUNK_BYTES = 1_280

    private enum class AsrDirection(val wireValue: String) {
        DOWNLINK("downlink"),
        UPLINK("uplink"),
    }

    private class AsrSession(
        val direction: AsrDirection,
        val eventId: String,
        val engine: Any,
        val recognizeEvent: Any,
    ) {
        private val bufferLock = Any()
        private val pcmOut = ByteArrayOutputStream(32_768)
        val finalized = AtomicBoolean(false)
        val partialInFlight = AtomicBoolean(false)

        @Volatile
        var lastPartialAtMs: Long = 0L

        @Volatile
        var lastPartialBytes: Int = 0

        fun appendPcm(bytes: ByteArray, offset: Int, length: Int) {
            if (length <= 0 || offset < 0 || offset + length > bytes.size) return
            synchronized(bufferLock) {
                val room = MAX_UTTERANCE_PCM_BYTES - pcmOut.size()
                if (room > 0) {
                    pcmOut.write(bytes, offset, length.coerceAtMost(room))
                }
            }
        }

        fun size(): Int = synchronized(bufferLock) { pcmOut.size() }

        fun snapshotPcm(): ByteArray = synchronized(bufferLock) { pcmOut.toByteArray() }
    }

    private val appContextRef = AtomicReference<Context?>()
    private val activeAsrSessions = ConcurrentHashMap<Int, AsrSession>()
    private val displayToOriginalText = ConcurrentHashMap<String, String>()
    private val threadId = AtomicInteger()

    @Volatile
    private var currentCallId: String = "call-default"

    private val bypassEngineThreadLocal = ThreadLocal.withInitial { false }
    private val bypassNlpThreadLocal = ThreadLocal.withInitial { false }
    private val bypassTtsThreadLocal = ThreadLocal.withInitial { false }

    private val workerExecutor = ThreadPoolExecutor(
        3,
        6,
        30L,
        TimeUnit.SECONDS,
        ArrayBlockingQueue(24),
        { r -> Thread(r, "Eta-AiAsstWorker-${threadId.incrementAndGet()}").apply { isDaemon = true } },
        ThreadPoolExecutor.DiscardOldestPolicy(),
    ).apply { allowCoreThreadTimeOut(true) }

    private val partialExecutor = ThreadPoolExecutor(
        1,
        2,
        20L,
        TimeUnit.SECONDS,
        ArrayBlockingQueue(4),
        { r -> Thread(r, "Eta-AiAsstPartial-${threadId.incrementAndGet()}").apply { isDaemon = true } },
        ThreadPoolExecutor.DiscardOldestPolicy(),
    ).apply { allowCoreThreadTimeOut(true) }

    fun install(
        module: XposedModule,
        rootLogger: ModuleLogger,
        classLoader: ClassLoader,
    ): HookInstallation {
        val hooks = HookRegistrar(module, rootLogger, "AiAsst")
        return hooks.install {
            hookApplicationContext(classLoader)
            hookEngineAsr(classLoader)
            hookNlpManager(classLoader)
            hookTtsManager(classLoader)
        }
    }

    private fun HookRegistrar.hookApplicationContext(classLoader: ClassLoader) {
        val onCreate = HookSupport.findMethod(Application::class.java, "onCreate")
        if (onCreate != null) {
            intercept(
                id = "aiasst.app.on_create",
                executable = onCreate,
                description = "AiAsst Application.onCreate",
            ) { chain ->
                val result = chain.proceed()
                (chain.thisObject as? Context)?.applicationContext?.let { ctx ->
                    appContextRef.compareAndSet(null, ctx)
                }
                result
            }
        }

        // 通话结束或切换时清理会话上下文，避免串台到下一通电话。
        val processManageClass = HookSupport.findClassOrNull(classLoader, PROCESS_MANAGE_CLASS)
        val unInit = processManageClass?.let { HookSupport.findMethod(it, "unInit") }
        if (unInit != null) {
            intercept(
                id = "aiasst.process.uninit",
                executable = unInit,
                description = "AiAsst ProcessManage.unInit",
            ) { chain ->
                val res = chain.proceed()
                activeAsrSessions.clear()
                displayToOriginalText.clear()
                val endedCallId = currentCallId
                currentCallId = "call-${UUID.randomUUID()}"
                resolveContext()?.let { ctx ->
                    workerExecutor.execute {
                        AiAsstBridgeClient.resetSession(ctx, logger, endedCallId)
                    }
                }
                res
            }
        }
    }

    private fun HookRegistrar.hookEngineAsr(classLoader: ClassLoader) {
        val eventClass = HookSupport.findClassOrNull(classLoader, EVENT_CLASS)
        val engineImplClass = resolveEngineImplClass(classLoader, eventClass)
        if (eventClass == null || engineImplClass == null) {
            missing(
                id = "aiasst.engine.class",
                description = "AiAsst AIVS EngineImpl",
                detail = "缺失目标类: engineImpl=${engineImplClass != null}, event=${eventClass != null}",
            )
            return
        }

        val postEventMethod = HookSupport.findMethod(engineImplClass, "postEvent", eventClass)
        if (postEventMethod == null) {
            missing(
                id = "aiasst.engine.post_event",
                description = "AiAsst EngineImpl.postEvent",
                detail = "未找到 postEvent(Event)",
            )
        } else {
            intercept(
                id = "aiasst.engine.post_event",
                executable = postEventMethod,
                description = "AiAsst EngineImpl.postEvent",
            ) { chain ->
                if (bypassEngineThreadLocal.get() == true) return@intercept chain.proceed()
                val engine = chain.thisObject ?: return@intercept chain.proceed()
                val direction = resolveAsrEngineDirection(classLoader, engine)
                    ?: return@intercept chain.proceed()
                if (!Prefs.isEnabled(Prefs.Keys.AIASST_CUSTOM_MODEL) ||
                    !Prefs.isEnabled(Prefs.Keys.AIASST_ASR_CUSTOM)
                ) {
                    return@intercept chain.proceed()
                }
                val event = chain.args.firstOrNull() ?: return@intercept chain.proceed()
                val fullName = invokeStringMethod(event, "getFullName").orEmpty()
                val eventId = invokeStringMethod(event, "getId").orEmpty()
                val engineKey = System.identityHashCode(engine)

                when (fullName) {
                    EVENT_ASR_RECOGNIZE -> {
                        activeAsrSessions[engineKey] = AsrSession(direction, eventId, engine, event)
                        true
                    }
                    EVENT_ASR_STREAM_FINISHED -> {
                        val session = activeAsrSessions.remove(engineKey) ?: return@intercept chain.proceed()
                        session.finalized.set(true)
                        dispatchFinalAsr(
                            classLoader = classLoader,
                            session = session,
                            finishEvent = event,
                            postEventMethod = postEventMethod,
                        )
                        true
                    }
                    else -> chain.proceed()
                }
            }
        }

        val postDataMethod = HookSupport.findMethod(
            engineImplClass,
            "postData",
            ByteArray::class.java,
            Int::class.javaPrimitiveType!!,
            Int::class.javaPrimitiveType!!,
            Boolean::class.javaPrimitiveType!!,
        )
        if (postDataMethod == null) {
            missing(
                id = "aiasst.engine.post_data",
                description = "AiAsst EngineImpl.postData",
                detail = "未找到 postData(byte[], int, int, boolean)",
            )
        } else {
            intercept(
                id = "aiasst.engine.post_data",
                executable = postDataMethod,
                description = "AiAsst EngineImpl.postData",
            ) { chain ->
                if (bypassEngineThreadLocal.get() == true) return@intercept chain.proceed()
                val engine = chain.thisObject ?: return@intercept chain.proceed()
                val session = activeAsrSessions[System.identityHashCode(engine)]
                    ?: return@intercept chain.proceed()
                val bytes = chain.args.getOrNull(0) as? ByteArray ?: return@intercept chain.proceed()
                val offset = (chain.args.getOrNull(1) as? Int) ?: 0
                val length = (chain.args.getOrNull(2) as? Int) ?: 0
                session.appendPcm(bytes, offset, length)
                maybeTriggerPartialAsr(classLoader, session)
                true
            }
        }
    }

    private fun HookRegistrar.hookNlpManager(classLoader: ClassLoader) {
        val nlpClass = HookSupport.findClassOrNull(classLoader, NLP_MANAGER_CLASS)
        val doNlp = nlpClass?.let {
            HookSupport.findMethod(it, "doNlp", String::class.java, String::class.java)
        }
        if (doNlp == null) {
            missing(
                id = "aiasst.nlp.do_nlp",
                description = "AiAsst NlpManager.doNlp",
                detail = "未找到 NlpManager.doNlp(String, String)",
            )
            return
        }
        intercept(
            id = "aiasst.nlp.do_nlp",
            executable = doNlp,
            description = "AiAsst NlpManager.doNlp",
        ) { chain ->
            if (bypassNlpThreadLocal.get() == true) return@intercept chain.proceed()
            if (!Prefs.isEnabled(Prefs.Keys.AIASST_CUSTOM_MODEL) ||
                !Prefs.isEnabled(Prefs.Keys.AIASST_LLM_CUSTOM)
            ) {
                return@intercept chain.proceed()
            }
            val manager = chain.thisObject ?: return@intercept chain.proceed()
            val rawQuery = chain.args.getOrNull(0) as? String ?: ""
            val nlpType = chain.args.getOrNull(1) as? String ?: ""
            val context = resolveContext() ?: return@intercept chain.proceed()
            val cleanQuery = unwrapDisplayQuery(rawQuery)

            workerExecutor.execute {
                val outcome = AiAsstBridgeClient.answerNlp(
                    context = context,
                    logger = logger,
                    callId = currentCallId,
                    query = cleanQuery,
                    nlpType = nlpType,
                )
                when (outcome) {
                    is AiAsstBridgeClient.NlpOutcome.Success -> {
                        val eventId = "eta-nlp-${UUID.randomUUID()}"
                        emitNlpBack(classLoader, outcome.beanJson, cleanQuery, eventId)
                        emitNlpFinish(classLoader)
                    }
                    is AiAsstBridgeClient.NlpOutcome.Fallback -> {
                        logger.warn("CallAI NLP fallback (${outcome.reason})")
                        if (outcome.allowStock && Prefs.isEnabled(Prefs.Keys.AIASST_FALLBACK_STOCK)) {
                            invokeWithBypass(bypassNlpThreadLocal) {
                                doNlp.invoke(manager, rawQuery, nlpType)
                            }
                        } else {
                            emitNlpFinish(classLoader)
                        }
                    }
                }
            }
            null
        }
    }

    private fun HookRegistrar.hookTtsManager(classLoader: ClassLoader) {
        val ttsClass = HookSupport.findClassOrNull(classLoader, TTS_MANAGER_CLASS)
        val eventClass = HookSupport.findClassOrNull(classLoader, EVENT_CLASS)
        val doTts = if (ttsClass != null && eventClass != null) {
            HookSupport.findMethod(ttsClass, "doTts", eventClass)
        } else {
            null
        }
        if (doTts == null) {
            missing(
                id = "aiasst.tts.do_tts",
                description = "AiAsst TtsManager.doTts",
                detail = "未找到 TtsManager.doTts(Event)",
            )
            return
        }
        intercept(
            id = "aiasst.tts.do_tts",
            executable = doTts,
            description = "AiAsst TtsManager.doTts",
        ) { chain ->
            if (bypassTtsThreadLocal.get() == true) return@intercept chain.proceed()
            if (!Prefs.isEnabled(Prefs.Keys.AIASST_CUSTOM_MODEL) ||
                !Prefs.isEnabled(Prefs.Keys.AIASST_TTS_CUSTOM)
            ) {
                return@intercept chain.proceed()
            }
            val ttsManager = chain.thisObject ?: return@intercept chain.proceed()
            val event = chain.args.firstOrNull() ?: return@intercept chain.proceed()
            val eventId = invokeStringMethod(event, "getId").orEmpty().ifBlank {
                "eta-tts-${UUID.randomUUID()}"
            }
            val payload = runCatching {
                HookSupport.findMethod(event.javaClass, "getPayload")?.invoke(event)
            }.getOrNull()
            val text = payload?.let { invokeStringMethod(it, "getText") }?.trim().orEmpty()
            if (text.isEmpty()) return@intercept chain.proceed()

            val context = resolveContext() ?: return@intercept chain.proceed()
            // 提前绑定事件 ID 与状态映射，确保 PlayRunnable 读取时序与原厂一致。
            runCatching {
                HookSupport.findMethod(ttsManager.javaClass, "setEventId", String::class.java)
                    ?.invoke(ttsManager, eventId)
                val mapField = HookSupport.findField(ttsManager.javaClass, "pathWaitDateHashMap")
                if (mapField != null && mapField.get(ttsManager) == null) {
                    mapField.set(ttsManager, java.util.HashMap<String, Boolean>())
                }
            }

            workerExecutor.execute {
                val outcome = AiAsstBridgeClient.synthesizeTts(context, logger, text)
                when (outcome) {
                    is AiAsstBridgeClient.TtsOutcome.Success -> {
                        logger.info("CallAI TTS synthesis source=${outcome.source}")
                        playPcmThroughTtsManager(context, classLoader, eventId, outcome.pcm16kMono)
                    }
                    is AiAsstBridgeClient.TtsOutcome.Fallback -> {
                        logger.warn("CallAI TTS fallback (${outcome.reason})")
                        if (outcome.allowStock && Prefs.isEnabled(Prefs.Keys.AIASST_FALLBACK_STOCK)) {
                            invokeWithBypass(bypassTtsThreadLocal) {
                                doTts.invoke(ttsManager, event)
                            }
                        }
                    }
                }
            }
            null
        }
    }

    private fun HookRegistrar.maybeTriggerPartialAsr(
        classLoader: ClassLoader,
        session: AsrSession,
    ) {
        if (!Prefs.isEnabled(Prefs.Keys.AIASST_PARTIAL_ASR) || session.finalized.get()) return
        val now = System.currentTimeMillis()
        val currentSize = session.size()
        if (now - session.lastPartialAtMs < PARTIAL_INTERVAL_MS ||
            currentSize - session.lastPartialBytes < PARTIAL_MIN_DELTA_BYTES
        ) {
            return
        }
        val context = resolveContext() ?: return
        if (!session.partialInFlight.compareAndSet(false, true)) return
        session.lastPartialAtMs = now
        session.lastPartialBytes = currentSize

        val pcmSnapshot = session.snapshotPcm()
        partialExecutor.execute {
            try {
                if (session.finalized.get()) return@execute
                val translate = Prefs.isEnabled(Prefs.Keys.AIASST_TRANSLATE_ENABLED)
                val outcome = AiAsstBridgeClient.recognizePcm(
                    context = context,
                    logger = logger,
                    callId = currentCallId,
                    direction = session.direction.wireValue,
                    pcm16kMono = pcmSnapshot,
                    isPartial = true,
                    translate = translate,
                )
                if (!session.finalized.get() && outcome is AiAsstBridgeClient.AsrOutcome.Success) {
                    val display = outcome.displayText.trim()
                    if (display.isNotEmpty()) {
                        emitRealTimeAsr(classLoader, session.direction, session.eventId, display)
                    }
                }
            } finally {
                session.partialInFlight.set(false)
            }
        }
    }

    private fun HookRegistrar.dispatchFinalAsr(
        classLoader: ClassLoader,
        session: AsrSession,
        finishEvent: Any,
        postEventMethod: Method,
    ) {
        val pcmBytes = session.snapshotPcm()
        val context = resolveContext()
        workerExecutor.execute {
            if (context == null) {
                replayUtteranceToStockEngine(classLoader, session, finishEvent, pcmBytes, postEventMethod)
                return@execute
            }
            val translate = Prefs.isEnabled(Prefs.Keys.AIASST_TRANSLATE_ENABLED)
            val outcome = AiAsstBridgeClient.recognizePcm(
                context = context,
                logger = logger,
                callId = currentCallId,
                direction = session.direction.wireValue,
                pcm16kMono = pcmBytes,
                isPartial = false,
                translate = translate,
            )
            when (outcome) {
                is AiAsstBridgeClient.AsrOutcome.Success -> {
                    val original = outcome.originalText.trim()
                    val display = outcome.displayText.trim()
                    if (original.isNotEmpty() && display.isNotEmpty() && display != original) {
                        if (displayToOriginalText.size > 128) displayToOriginalText.clear()
                        displayToOriginalText[display] = original
                    }
                    completeAsrManagerState(classLoader, session.direction, session.eventId, display)
                    if (display.isNotEmpty()) {
                        emitAsrBack(classLoader, session.direction, session.eventId, display)
                    }
                    emitAsrFinish(classLoader, session.direction, session.eventId, display)
                }
                is AiAsstBridgeClient.AsrOutcome.Fallback -> {
                    logger.warn("CallAI ASR fallback (${session.direction.wireValue}: ${outcome.reason})")
                    if (outcome.allowStock && Prefs.isEnabled(Prefs.Keys.AIASST_FALLBACK_STOCK)) {
                        replayUtteranceToStockEngine(classLoader, session, finishEvent, pcmBytes, postEventMethod)
                    } else {
                        completeAsrManagerState(classLoader, session.direction, session.eventId, "")
                        emitAsrFinish(classLoader, session.direction, session.eventId, "")
                    }
                }
            }
        }
    }

    private fun HookRegistrar.replayUtteranceToStockEngine(
        classLoader: ClassLoader,
        session: AsrSession,
        finishEvent: Any,
        pcmBytes: ByteArray,
        postEventMethod: Method,
    ) {
        val postDataMethod = HookSupport.findMethod(
            session.engine.javaClass,
            "postData",
            ByteArray::class.java,
            Int::class.javaPrimitiveType!!,
            Int::class.javaPrimitiveType!!,
            Boolean::class.javaPrimitiveType!!,
        )
        invokeWithBypass(bypassEngineThreadLocal) {
            runCatching {
                postEventMethod.invoke(session.engine, session.recognizeEvent)
                if (postDataMethod != null && pcmBytes.isNotEmpty()) {
                    var offset = 0
                    while (offset < pcmBytes.size) {
                        val len = (pcmBytes.size - offset).coerceAtMost(STOCK_REPLAY_CHUNK_BYTES)
                        postDataMethod.invoke(session.engine, pcmBytes, offset, len, false)
                        offset += len
                    }
                }
                postEventMethod.invoke(session.engine, finishEvent)
            }.onFailure { throwable ->
                logger.warn("Stock ASR replay failed: type=${throwable.safeLogType()}")
                completeAsrManagerState(classLoader, session.direction, session.eventId, "")
                emitAsrFinish(classLoader, session.direction, session.eventId, "")
            }
        }
    }

    private fun playPcmThroughTtsManager(
        context: Context,
        classLoader: ClassLoader,
        eventId: String,
        pcm16kMono: ByteArray,
    ) {
        val safeId = eventId.replace(Regex("[^a-zA-Z0-9_-]"), "_").ifBlank { "tts" }
        cleanupOldTtsFiles(context.cacheDir)
        val outFile = File(context.cacheDir, "eta_tts_${safeId}_${System.currentTimeMillis()}.pcm")
        FileOutputStream(outFile).use { it.write(pcm16kMono) }

        val pm = processManageInstance(classLoader) ?: return
        HookSupport.findMethod(pm.javaClass, "onTtsDataStart", String::class.java)
            ?.invoke(pm, outFile.absolutePath)
        HookSupport.findMethod(pm.javaClass, "onTtsDataOver", String::class.java)
            ?.invoke(pm, outFile.absolutePath)
    }

    private fun completeAsrManagerState(
        classLoader: ClassLoader,
        direction: AsrDirection,
        eventId: String,
        text: String,
    ) {
        val mgr = when (direction) {
            AsrDirection.DOWNLINK -> singletonInstance(classLoader, DOWNLINK_ASR_CLASS)
            AsrDirection.UPLINK -> singletonInstance(classLoader, UPLINK_ASR_CLASS)
        } ?: return

        runCatching {
            val asrMgrClass = HookSupport.findClassOrNull(classLoader, ASR_MANAGER_CLASS) ?: mgr.javaClass
            HookSupport.findField(asrMgrClass, "payloadIsFinal")?.setBoolean(mgr, true)
            HookSupport.findField(asrMgrClass, "inDialogFinish")?.setBoolean(mgr, true)
            HookSupport.findField(asrMgrClass, "realTimeAsrText")?.set(mgr, "")
            HookSupport.findField(asrMgrClass, "asrResult")?.set(mgr, text)
            val mEventIdField = HookSupport.findField(asrMgrClass, "mEventId")
            if (mEventIdField?.get(mgr) == eventId) {
                mEventIdField.set(mgr, null)
            }
            @Suppress("UNCHECKED_CAST")
            val map = HookSupport.findField(asrMgrClass, "asrAnswerMap")?.get(mgr) as? MutableMap<String, String>
            if (map != null && text.isNotEmpty()) {
                map[eventId] = text
            }
        }
    }

    private fun emitRealTimeAsr(
        classLoader: ClassLoader,
        direction: AsrDirection,
        eventId: String,
        text: String,
    ) {
        val pm = processManageInstance(classLoader) ?: return
        val methodName = if (direction == AsrDirection.DOWNLINK) {
            "onDownLinkAsrRealTimeResult"
        } else {
            "onUpLinkAsrRealTimeResult"
        }
        runCatching {
            HookSupport.findMethod(pm.javaClass, methodName, String::class.java, String::class.java)
                ?.invoke(pm, eventId, text)
        }
    }

    private fun emitAsrBack(
        classLoader: ClassLoader,
        direction: AsrDirection,
        eventId: String,
        text: String,
    ) {
        val pm = processManageInstance(classLoader) ?: return
        val methodName = if (direction == AsrDirection.DOWNLINK) {
            "onDownLinkAsrBack"
        } else {
            "onUpLinkAsrBack"
        }
        runCatching {
            HookSupport.findMethod(
                pm.javaClass,
                methodName,
                String::class.java,
                String::class.java,
                Boolean::class.javaPrimitiveType!!,
            )?.invoke(pm, eventId, text, false)
        }
    }

    private fun emitAsrFinish(
        classLoader: ClassLoader,
        direction: AsrDirection,
        eventId: String,
        text: String,
    ) {
        val pm = processManageInstance(classLoader) ?: return
        runCatching {
            if (direction == AsrDirection.DOWNLINK) {
                HookSupport.findMethod(
                    pm.javaClass,
                    "onDownLinkAsrFinish",
                    String::class.java,
                    String::class.java,
                    Boolean::class.javaPrimitiveType!!,
                )?.invoke(pm, eventId, text, false)
            } else {
                HookSupport.findMethod(
                    pm.javaClass,
                    "onUpLinkAsrFinish",
                    String::class.java,
                    Boolean::class.javaPrimitiveType!!,
                )?.invoke(pm, eventId, false)
            }
        }
    }

    private fun emitNlpBack(
        classLoader: ClassLoader,
        payloadJson: String,
        query: String,
        eventId: String,
    ) {
        val pm = processManageInstance(classLoader) ?: return
        runCatching {
            HookSupport.findMethod(
                pm.javaClass,
                "onNlpBack",
                String::class.java,
                String::class.java,
                String::class.java,
            )?.invoke(pm, payloadJson, query, eventId)
        }
    }

    private fun emitNlpFinish(classLoader: ClassLoader) {
        val pm = processManageInstance(classLoader) ?: return
        runCatching {
            HookSupport.findMethod(pm.javaClass, "onNlpFinish")?.invoke(pm)
        }
    }

    private fun resolveAsrEngineDirection(classLoader: ClassLoader, engine: Any): AsrDirection? {
        val dlMgr = singletonInstance(classLoader, DOWNLINK_ASR_CLASS)
        val dlEngine = dlMgr?.let {
            runCatching { HookSupport.findMethod(it.javaClass, "getEngine")?.invoke(it) }.getOrNull()
        }
        if (dlEngine === engine) return AsrDirection.DOWNLINK

        val ulMgr = singletonInstance(classLoader, UPLINK_ASR_CLASS)
        val ulEngine = ulMgr?.let {
            runCatching { HookSupport.findMethod(it.javaClass, "getEngine")?.invoke(it) }.getOrNull()
        }
        if (ulEngine === engine) return AsrDirection.UPLINK
        return null
    }

    private fun resolveEngineImplClass(classLoader: ClassLoader, eventClass: Class<*>?): Class<*>? {
        HookSupport.findClassOrNull(classLoader, ENGINE_IMPL_CLASS)?.let { return it }
        // 若未来小爱通话包重新混淆了 `EngineImpl` 类名，可回退到挂钩父类方法或扫描方法匹配。
        val base = HookSupport.findClassOrNull(classLoader, ENGINE_BASE_CLASS) ?: return null
        if (eventClass != null) {
            for (suffix in listOf("a", "b", "c", "d", "e", "f", "g", "h")) {
                val candidate = HookSupport.findClassOrNull(classLoader, "com.xiaomi.ai.android.core.$suffix")
                    ?: continue
                if (base.isAssignableFrom(candidate) &&
                    HookSupport.findMethod(candidate, "postEvent", eventClass) != null
                ) {
                    return candidate
                }
            }
        }
        return null
    }

    private fun processManageInstance(classLoader: ClassLoader): Any? =
        singletonInstance(classLoader, PROCESS_MANAGE_CLASS)

    private fun singletonInstance(classLoader: ClassLoader, className: String): Any? =
        runCatching {
            val clazz = HookSupport.findClassOrNull(classLoader, className) ?: return null
            HookSupport.findMethod(clazz, "ins")?.invoke(null)
        }.getOrNull()

    private fun resolveContext(): Context? {
        appContextRef.get()?.let { return it }
        val app = runCatching {
            val atClass = Class.forName("android.app.ActivityThread")
            atClass.getDeclaredMethod("currentApplication").invoke(null) as? Application
        }.getOrNull()
        val ctx = app?.applicationContext
        if (ctx != null) appContextRef.compareAndSet(null, ctx)
        return ctx
    }

    private fun invokeStringMethod(target: Any, methodName: String): String? =
        runCatching {
            HookSupport.findMethod(target.javaClass, methodName)?.invoke(target) as? String
        }.getOrNull()

    internal fun unwrapDisplayQuery(query: String): String {
        val splitIdx = query.indexOf("_split_")
        val splitBIdx = query.indexOf("_splitb_")
        val delimiterIdx = when {
            splitIdx >= 0 && splitBIdx >= 0 -> minOf(splitIdx, splitBIdx)
            splitIdx >= 0 -> splitIdx
            splitBIdx >= 0 -> splitBIdx
            else -> -1
        }
        if (delimiterIdx < 0) return unwrapSingleDisplaySegment(query)
        val callerPart = unwrapSingleDisplaySegment(query.substring(0, delimiterIdx))
        val suffixPart = query.substring(delimiterIdx)
        return callerPart + suffixPart
    }

    private fun unwrapSingleDisplaySegment(segment: String): String {
        displayToOriginalText[segment]?.let { return it }
        val trimmed = segment.trim()
        displayToOriginalText[trimmed]?.let { return it }
        val newlineIdx = segment.indexOf('\n')
        return if (newlineIdx > 0) segment.substring(0, newlineIdx).trim() else segment
    }

    private inline fun invokeWithBypass(flag: ThreadLocal<Boolean>, block: () -> Unit) {
        val prev = flag.get() == true
        flag.set(true)
        try {
            block()
        } finally {
            flag.set(prev)
        }
    }

    private fun cleanupOldTtsFiles(cacheDir: File) {
        val cutoff = System.currentTimeMillis() - 10 * 60_000L
        cacheDir.listFiles()?.forEach { file ->
            if (file.name.startsWith("eta_tts_") && file.lastModified() < cutoff) {
                runCatching { file.delete() }
            }
        }
    }
}
