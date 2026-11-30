package io.github.mangi.eta.ui.screens.settings

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.mangi.eta.agent.callai.CallAiBridgeProvider
import io.github.mangi.eta.agent.callai.CallAiServiceBackend
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import android.content.Context
import android.content.SharedPreferences
import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.itos.coui.dialog.CouiDialogAction
import com.itos.coui.dialog.CouiDialogPlacement
import com.itos.coui.dialog.Dialog
import com.itos.coui.layout.Divider
import com.itos.coui.menu.rememberCouiWindowBackdrop
import com.itos.coui.theme.CouiTheme
import io.github.libxposed.service.XposedService
import io.github.mangi.eta.EtaApp
import io.github.mangi.eta.R
import io.github.mangi.eta.config.Prefs
import io.github.mangi.eta.data.model.AppearanceUiStyle
import io.github.mangi.eta.data.model.CallAiAsrBackend
import io.github.mangi.eta.data.model.CallAiSettings
import io.github.mangi.eta.data.model.CallAiTranslateMode
import io.github.mangi.eta.data.model.CallAiTtsBackend
import io.github.mangi.eta.data.model.ProviderAuthModes
import io.github.mangi.eta.data.model.ProviderTypes
import io.github.mangi.eta.data.model.enabledModel
import io.github.mangi.eta.data.model.runtimeProviderType
import io.github.mangi.eta.data.repository.ModelRepository
import io.github.mangi.eta.data.repository.ProviderRepository
import io.github.mangi.eta.data.repository.RemoteModelFetcher
import io.github.mangi.eta.data.repository.RuntimeConfigRepository
import io.github.mangi.eta.ui.app.EnhancementSettingsHistory
import io.github.mangi.eta.ui.app.LocalUiStyle
import io.github.mangi.eta.ui.components.MiuixScaffoldPage
import io.github.mangi.eta.ui.components.OptionalModelPickerContent
import io.github.mangi.eta.ui.components.coui.CouiDropdownPreference
import io.github.mangi.eta.ui.components.coui.CouiPageBottomSpacer
import io.github.mangi.eta.ui.components.coui.CouiPreference
import io.github.mangi.eta.ui.components.coui.CouiScaffoldPage
import io.github.mangi.eta.ui.components.coui.CouiSwitchPreference
import io.github.mangi.eta.ui.components.coui.rememberCouiDialogMaterial
import io.github.mangi.eta.ui.model.AgentModelPickerProjector
import io.github.mangi.eta.ui.voice.SpeechField
import io.github.mangi.eta.ui.voice.SpeechFieldColumn
import io.github.mangi.eta.ui.voice.SpeechGroupCard
import io.github.mangi.eta.ui.voice.SpeechNote
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.overlay.OverlayBottomSheet
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.OverlayDropdownPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference

private enum class CallAiPickerTarget {
    ASR,
    TRANSLATE,
    LLM,
    TTS,
}

@Composable
internal fun CallAiSettingsScreen(
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var prefs by remember { mutableStateOf(Prefs.remotePreferencesForUi(EtaApp.serviceInstance)) }
    val history = remember(context.applicationContext) { EnhancementSettingsHistory(context) }
    DisposableEffect(Unit) {
        val listener = object : EtaApp.ServiceStateListener {
            override fun onServiceStateChanged(service: XposedService?) {
                prefs = Prefs.remotePreferencesForUi(service)
                prefs?.let(history::captureConnected)
            }
        }
        EtaApp.addServiceStateListener(listener, notifyImmediately = true)
        onDispose { EtaApp.removeServiceStateListener(listener) }
    }

    val providers by ProviderRepository.providersFlow().collectAsState(initial = emptyList())
    val primaryProviderId by RuntimeConfigRepository.selectedProviderIdFlow().collectAsState(initial = null)
    val primaryModelId by RuntimeConfigRepository.selectedModelIdFlow().collectAsState(initial = null)
    val settings by RuntimeConfigRepository.callAiSettingsFlow().collectAsState(initial = CallAiSettings())

    LaunchedEffect(Unit) {
        RuntimeConfigRepository.ensureDefaults(EtaApp.serviceInstance)
    }

    var ignoresBattery by remember { mutableStateOf(CallAiBridgeProvider.isIgnoringBatteryOptimizations(context)) }
    var probing by remember { mutableStateOf(false) }
    var probeSummary by remember { mutableStateOf<String?>(null) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                ignoresBattery = CallAiBridgeProvider.isIgnoringBatteryOptimizations(context)
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val probe: () -> Unit = {
        if (!probing) {
            probing = true
            scope.launch {
                try {
                    probeSummary = withContext(Dispatchers.IO) {
                        val response = context.contentResolver.call(CallAiBridgeProvider.uri(), CallAiBridgeProvider.METHOD_PING, null, null)
                        check(response?.getBoolean(CallAiServiceBackend.KEY_OK) == true) { "通道未响应" }
                        val models = CallAiServiceBackend.probeConnectivity(context)
                        "应用内通道正常（不代表已验证小爱跨进程 Hook）\n" +
                            "LLM：${models.llmSummary}\nASR：${models.asrSummary}\nTTS：${models.ttsSummary}\n${models.remoteDetail}\n" +
                            "模型列表可达不代表语音接口可用；实际通话以 Hook 日志为准。"
                    }
                } catch (_: Exception) {
                    probeSummary = "自检未完成，请检查网络、模型配置及日志。"
                } finally { probing = false }
            }
        }
    }

    val pickerState = remember(providers, primaryProviderId, primaryModelId) {
        AgentModelPickerProjector.project(providers, primaryProviderId, primaryModelId)
    }
    val primaryModelName = pickerState.selectedModel?.displayName

    fun modelSummary(explicitId: String?, autoLabel: String): String {
        val resolved = explicitId?.takeIf { it.isNotBlank() }?.let { providers.enabledModel(it) }
        return if (resolved != null) {
            "${resolved.provider.name} / ${resolved.model.displayName}"
        } else {
            autoLabel
        }
    }

    fun updateSettings(transform: (CallAiSettings) -> CallAiSettings) {
        scope.launch {
            RuntimeConfigRepository.setCallAiSettings(transform(settings))
        }
    }

    var activePicker by remember { mutableStateOf<CallAiPickerTarget?>(null) }
    var syncingSpeechModels by remember { mutableStateOf(false) }

    val syncSpeechModels: () -> Unit = {
        if (!syncingSpeechModels) {
            syncingSpeechModels = true
            scope.launch {
                try {
                    val orderedProviders = buildList {
                        primaryProviderId?.let { sel ->
                            providers.firstOrNull { it.id == sel && it.isEnabled }?.let(::add)
                        }
                        providers.filterTo(this) { it.isEnabled && it.id != primaryProviderId }
                    }.filter {
                        it.authMode == ProviderAuthModes.API_KEY &&
                            it.runtimeProviderType == ProviderTypes.OPENAI_COMPATIBLE &&
                            (!it.isBuiltIn || it.apiKey.isNotBlank())
                    }
                    var addedCount = 0
                    var discoveredCount = 0
                    for (provider in orderedProviders) {
                        val fetched = RemoteModelFetcher.fetchAudioCapableModels(provider).getOrNull() ?: continue
                        discoveredCount += fetched.size
                        val missing = ModelRepository.newRemoteModels(provider.id, fetched)
                        for (candidate in missing) {
                            runCatching {
                                ModelRepository.saveModel(provider.id, candidate.copy(isEnabled = true))
                                addedCount++
                            }
                        }
                    }
                    val message = when {
                        addedCount > 0 -> "已同步新增 $addedCount 个语音模型（共探测到 $discoveredCount 个）"
                        discoveredCount > 0 -> "语音模型均已在列表中（共 $discoveredCount 个）"
                        else -> "未从已启用服务商探测到 ASR/TTS 模型"
                    }
                    Toast.makeText(context.applicationContext, message, Toast.LENGTH_SHORT).show()
                } finally {
                    syncingSpeechModels = false
                }
            }
        }
    }

    val pageTitle = stringResource(R.string.call_ai_settings_title)
    val pickerTitle = when (activePicker) {
        CallAiPickerTarget.ASR -> stringResource(R.string.call_ai_asr_model)
        CallAiPickerTarget.TRANSLATE -> stringResource(R.string.call_ai_translate_model)
        CallAiPickerTarget.LLM -> stringResource(R.string.call_ai_llm_model)
        CallAiPickerTarget.TTS -> stringResource(R.string.call_ai_tts_model)
        null -> ""
    }
    val primaryFollowLabel = primaryModelName?.let {
        "${stringResource(R.string.call_ai_follow_primary_llm)} ($it)"
    } ?: stringResource(R.string.call_ai_follow_primary_llm)

    val pickerSelectedId = when (activePicker) {
        CallAiPickerTarget.ASR -> settings.asrModelId?.let { providers.enabledModel(it)?.model?.id }
        CallAiPickerTarget.TRANSLATE -> settings.translateModelId?.let { providers.enabledModel(it)?.model?.id }
        CallAiPickerTarget.LLM -> settings.llmModelId?.let { providers.enabledModel(it)?.model?.id }
        CallAiPickerTarget.TTS -> settings.ttsModelId?.let { providers.enabledModel(it)?.model?.id }
        null -> null
    }
    val pickerFollowTitle = when (activePicker) {
        CallAiPickerTarget.ASR -> stringResource(R.string.call_ai_asr_model_auto)
        CallAiPickerTarget.TTS -> stringResource(R.string.call_ai_tts_model_auto)
        CallAiPickerTarget.TRANSLATE,
        CallAiPickerTarget.LLM,
        null -> stringResource(R.string.call_ai_follow_primary_llm)
    }
    val pickerFollowSubtitle = when (activePicker) {
        CallAiPickerTarget.ASR -> stringResource(R.string.call_ai_asr_model_auto_hint)
        CallAiPickerTarget.TTS -> stringResource(R.string.call_ai_tts_model_auto_hint)
        CallAiPickerTarget.TRANSLATE,
        CallAiPickerTarget.LLM,
        null -> primaryModelName?.let { "当前主模型：$it" } ?: stringResource(R.string.call_ai_follow_primary_llm_hint)
    }

    val onPickerSelect: (String?) -> Unit = { selectedModelId ->
        val target = activePicker
        activePicker = null
        updateSettings { cur ->
            when (target) {
                CallAiPickerTarget.ASR -> cur.copy(asrModelId = selectedModelId)
                CallAiPickerTarget.TRANSLATE -> cur.copy(translateModelId = selectedModelId)
                CallAiPickerTarget.LLM -> cur.copy(llmModelId = selectedModelId)
                CallAiPickerTarget.TTS -> cur.copy(ttsModelId = selectedModelId)
                null -> cur
            }
        }
    }

    val asrBackendLabels = listOf(
        "自动优先 (OpenAI / Whisper → Eta 内置语音 → 原厂)",
        "强制 OpenAI /audio/transcriptions (Whisper)",
        "强制 OpenAI Audio Chat (Omni 多模态)",
        "强制 Eta 内置语音识别 (通义/豆包/MiMo/DeepSeek)",
        "仅用小米原厂语音识别",
    )
    val translateModeLabels = listOf(
        "外语实时译为中文（中文通话免译）",
        "中英双向实时互译 (ZH ↔ EN)",
        "全部实时译为指定目标语言",
    )
    val ttsBackendLabels = listOf(
        "自动优先 (OpenAI TTS → Eta 内置语音 → 原厂)",
        "强制 OpenAI /audio/speech",
        "强制 Eta 内置语音合成",
        "仅用小米原厂语音合成",
        "本机离线神经 TTS（Kokoro / Sherpa）",
        "Eta 内置 Matcha（离线，无需独立应用）",
    )

    val noteText = stringResource(R.string.call_ai_settings_note)

    @Composable
    fun SectionsBody() {
        CallAiHookSection(context = context, prefs = prefs, history = history)
        SpeechGroupCard(title = "连接与后台运行") {
            CallAiArrowRow(
                title = if (ignoresBattery) "已豁免系统电池优化" else "后台运行可能受限",
                summary = "在系统应用信息中，将电池策略设为“无限制”，允许后台运行。HyperOS 策略与系统电池优化豁免分开管理。",
                onClick = {
                    runCatching { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))) }
                },
            )
            CallAiDividerIfCoui()
            CallAiArrowRow(title = if (probing) "正在检查通道和模型列表…" else "检查连接与模型配置",
                summary = probeSummary ?: "检查应用内服务通道、当前模型配置和服务商模型列表连接；不发起电话。", onClick = probe)
        }

        SpeechGroupCard(title = stringResource(R.string.call_ai_group_asr)) {
            CallAiDropdownRow(
                title = stringResource(R.string.call_ai_asr_backend),
                items = asrBackendLabels,
                selectedIndex = settings.asrBackend.ordinal,
                onSelect = { idx ->
                    CallAiAsrBackend.entries.getOrNull(idx)?.let { next ->
                        updateSettings { it.copy(asrBackend = next) }
                    }
                },
            )
            CallAiDividerIfCoui()
            CallAiArrowRow(
                title = stringResource(R.string.call_ai_asr_model),
                summary = modelSummary(
                    settings.asrModelId,
                    stringResource(R.string.call_ai_asr_model_auto),
                ),
                onClick = { activePicker = CallAiPickerTarget.ASR },
            )
            CallAiDividerIfCoui()
            CallAiArrowRow(
                title = if (syncingSpeechModels) {
                    stringResource(R.string.call_ai_sync_speech_models_running)
                } else {
                    stringResource(R.string.call_ai_sync_speech_models)
                },
                summary = stringResource(R.string.call_ai_sync_speech_models_summary),
                onClick = syncSpeechModels,
            )
        }

        SpeechGroupCard(title = stringResource(R.string.call_ai_group_translate)) {
            CallAiDropdownRow(
                title = stringResource(R.string.call_ai_translate_mode),
                items = translateModeLabels,
                selectedIndex = settings.translateMode.ordinal,
                onSelect = { idx ->
                    CallAiTranslateMode.entries.getOrNull(idx)?.let { next ->
                        updateSettings { it.copy(translateMode = next) }
                    }
                },
            )
            CallAiDividerIfCoui()
            CallAiArrowRow(
                title = stringResource(R.string.call_ai_translate_model),
                summary = modelSummary(settings.translateModelId, primaryFollowLabel),
                onClick = { activePicker = CallAiPickerTarget.TRANSLATE },
            )
        }

        SpeechGroupCard(title = stringResource(R.string.call_ai_group_llm)) {
            CallAiArrowRow(
                title = stringResource(R.string.call_ai_llm_model),
                summary = modelSummary(settings.llmModelId, primaryFollowLabel),
                onClick = { activePicker = CallAiPickerTarget.LLM },
            )
        }

        SpeechGroupCard(title = stringResource(R.string.call_ai_group_tts)) {
            CallAiDropdownRow(
                title = stringResource(R.string.call_ai_tts_backend),
                items = ttsBackendLabels,
                selectedIndex = settings.ttsBackend.ordinal,
                onSelect = { idx ->
                    CallAiTtsBackend.entries.getOrNull(idx)?.let { next ->
                        updateSettings { it.copy(ttsBackend = next) }
                    }
                },
            )
            CallAiDividerIfCoui()
            if (settings.ttsBackend == CallAiTtsBackend.EMBEDDED_MATCHA) SpeechNote(
                "当前 Matcha 中英单音色已内置；推理库和模型均在 Eta 内，无需另装 TTS 应用。大模型生成文字后，在本机合成并发送至通话音轨。",
            ) else if (settings.ttsBackend == CallAiTtsBackend.LOCAL_OFFLINE) CallAiArrowRow(
                title = "本地音色设置与试听",
                summary = "使用独立的本机离线引擎。打开引擎应用选择音色；失败时是否使用小米原厂合成，仍由原厂回退开关控制。",
                onClick = {
                    val intent = context.packageManager.getLaunchIntentForPackage(settings.localTtsEngine)
                    if (intent != null) context.startActivity(intent)
                    else Toast.makeText(context, "请先安装 Kokoro / Sherpa 离线 TTS 引擎", Toast.LENGTH_LONG).show()
                },
            ) else CallAiArrowRow(
                title = stringResource(R.string.call_ai_tts_model),
                summary = modelSummary(
                    settings.ttsModelId,
                    stringResource(R.string.call_ai_tts_model_auto),
                ),
                onClick = { activePicker = CallAiPickerTarget.TTS },
            )
        }

        SpeechGroupCard(title = stringResource(R.string.call_ai_group_advanced)) {
            SpeechFieldColumn {
                SpeechField(
                    label = stringResource(R.string.call_ai_asr_language_hint),
                    value = settings.asrLanguage,
                    onChange = { v -> updateSettings { it.copy(asrLanguage = v.trim()) } },
                )
                if (settings.translateMode == CallAiTranslateMode.TO_TARGET) {
                    SpeechField(
                        label = stringResource(R.string.call_ai_translate_target_lang),
                        value = settings.translateTargetLang,
                        onChange = { v -> updateSettings { it.copy(translateTargetLang = v) } },
                    )
                }
                if (settings.ttsBackend !in setOf(CallAiTtsBackend.LOCAL_OFFLINE, CallAiTtsBackend.EMBEDDED_MATCHA)) SpeechField(
                    label = stringResource(R.string.call_ai_tts_voice_label),
                    value = settings.ttsVoice,
                    onChange = { v -> updateSettings { it.copy(ttsVoice = v.trim()) } },
                )
                SpeechField(
                    label = stringResource(R.string.call_ai_llm_persona_hint),
                    value = settings.llmPersonaPrompt,
                    singleLine = false,
                    onChange = { v -> updateSettings { it.copy(llmPersonaPrompt = v) } },
                )
            }
        }

        SpeechNote(noteText)
    }

    when (LocalUiStyle.current) {
        AppearanceUiStyle.COUI -> {
            CouiScaffoldPage(
                title = pageTitle,
                onBack = onBack,
                overlay = {
                    val dark = CouiTheme.isDark
                    Dialog(
                        visible = activePicker != null,
                        onDismissRequest = { activePicker = null },
                        dark = dark,
                        title = pickerTitle,
                        confirmAction = CouiDialogAction(
                            text = stringResource(R.string.action_close),
                            onClick = { activePicker = null },
                        ),
                        placement = CouiDialogPlacement.Bottom,
                        material = rememberCouiDialogMaterial(dark),
                        backdrop = rememberCouiWindowBackdrop(),
                    ) {
                        OptionalModelPickerContent(
                            pickerState = pickerState,
                            selectedSecondaryModelId = pickerSelectedId,
                            followTitle = pickerFollowTitle,
                            followSubtitle = pickerFollowSubtitle,
                            onSelectModel = onPickerSelect,
                        )
                    }
                },
            ) {
                SectionsBody()
                CouiPageBottomSpacer()
            }
        }

        AppearanceUiStyle.MIUIX -> {
            MiuixScaffoldPage(
                title = pageTitle,
                onBack = onBack,
                overlay = {
                    OverlayBottomSheet(
                        show = activePicker != null,
                        title = pickerTitle,
                        onDismissRequest = { activePicker = null },
                        insideMargin = DpSize(0.dp, 0.dp),
                    ) {
                        OptionalModelPickerContent(
                            pickerState = pickerState,
                            selectedSecondaryModelId = pickerSelectedId,
                            followTitle = pickerFollowTitle,
                            followSubtitle = pickerFollowSubtitle,
                            onSelectModel = onPickerSelect,
                        )
                    }
                },
            ) {
                item(key = "call_ai_sections") {
                    Column {
                        SectionsBody()
                    }
                }
            }
        }
    }
}

@Composable
private fun CallAiHookSection(
    context: Context,
    prefs: SharedPreferences?,
    history: EnhancementSettingsHistory,
) {
    val rows = listOf(
        Prefs.Keys.AIASST_CUSTOM_MODEL to stringResource(R.string.call_ai_hook_master),
        Prefs.Keys.AIASST_ASR_CUSTOM to stringResource(R.string.call_ai_hook_asr),
        Prefs.Keys.AIASST_PARTIAL_ASR to stringResource(R.string.call_ai_hook_partial),
        Prefs.Keys.AIASST_TRANSLATE_ENABLED to stringResource(R.string.call_ai_hook_translate),
        Prefs.Keys.AIASST_LLM_CUSTOM to stringResource(R.string.call_ai_hook_llm),
        Prefs.Keys.AIASST_TTS_CUSTOM to stringResource(R.string.call_ai_hook_tts),
        Prefs.Keys.AIASST_FALLBACK_STOCK to stringResource(R.string.call_ai_hook_fallback),
    )
    SpeechGroupCard(title = stringResource(R.string.call_ai_group_hooks)) {
        rows.forEachIndexed { index, (key, title) ->
            if (index > 0) CallAiDividerIfCoui()
            CallAiRemoteSwitchRow(
                context = context,
                prefs = prefs,
                history = history,
                title = title,
                key = key,
            )
        }
    }
}

@Composable
private fun CallAiRemoteSwitchRow(
    context: Context,
    prefs: SharedPreferences?,
    history: EnhancementSettingsHistory,
    title: String,
    key: String,
) {
    val enabled = prefs != null
    val defaultValue = Prefs.Keys.BOOLEAN_DEFAULTS[key] ?: true
    var checked by remember(prefs, key) {
        mutableStateOf(prefs?.getBoolean(key, defaultValue) ?: history.checked(key, defaultValue))
    }
    DisposableEffect(prefs, key) {
        val target = prefs ?: return@DisposableEffect onDispose {}
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { changedPrefs, changedKey ->
            if (changedKey == key) {
                checked = changedPrefs.getBoolean(key, defaultValue)
            }
        }
        target.registerOnSharedPreferenceChangeListener(listener)
        onDispose { target.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    val onToggle: (Boolean) -> Unit = { value ->
        val target = prefs
        if (target != null) {
            val committed = runCatching { target.edit().putBoolean(key, value).commit() }.getOrDefault(false)
            if (committed) {
                checked = value
                history.recordCommittedBoolean(key, value)
            } else {
                Toast.makeText(
                    context.applicationContext,
                    context.getString(R.string.settings_write_failed),
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }
    when (LocalUiStyle.current) {
        AppearanceUiStyle.COUI -> CouiSwitchPreference(
            title = title,
            checked = checked,
            enabled = enabled,
            onCheckedChange = onToggle,
        )
        AppearanceUiStyle.MIUIX -> SwitchPreference(
            title = title,
            checked = checked,
            enabled = enabled,
            onCheckedChange = onToggle,
        )
    }
}

@Composable
private fun CallAiDropdownRow(
    title: String,
    items: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
) {
    val safeIndex = selectedIndex.coerceIn(0, (items.size - 1).coerceAtLeast(0))
    when (LocalUiStyle.current) {
        AppearanceUiStyle.COUI -> CouiDropdownPreference(
            title = title,
            items = items,
            selectedIndex = safeIndex,
            onSelectedIndexChange = onSelect,
        )
        AppearanceUiStyle.MIUIX -> OverlayDropdownPreference(
            title = title,
            items = items,
            selectedIndex = safeIndex,
            onSelectedIndexChange = onSelect,
        )
    }
}

@Composable
private fun CallAiArrowRow(
    title: String,
    summary: String,
    onClick: () -> Unit,
) {
    when (LocalUiStyle.current) {
        AppearanceUiStyle.COUI -> CouiPreference(
            title = title,
            summary = summary,
            onClick = onClick,
        )
        AppearanceUiStyle.MIUIX -> ArrowPreference(
            title = title,
            summary = summary,
            onClick = onClick,
        )
    }
}

@Composable
private fun ColumnScope.CallAiDividerIfCoui() {
    if (LocalUiStyle.current == AppearanceUiStyle.COUI) {
        Divider()
    }
}
