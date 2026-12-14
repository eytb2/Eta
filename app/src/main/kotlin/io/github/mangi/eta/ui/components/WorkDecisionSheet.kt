package io.github.mangi.eta.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.work.*
import io.github.mangi.eta.ui.app.LocalAppearanceSettings
import kotlinx.coroutines.*
import org.json.JSONObject
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassBottomSheet
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal data class WorkDecision(
    val taskId: String, val requestId: String, val tool: String, val details: String,
    val contract: String? = null, val verify: Boolean = false,
)

internal fun workDecision(task: JSONObject): WorkDecision? {
    val id = task.optString("id")
    return when (task.optString("state")) {
        "awaiting_approval" -> {
            val request = task.optJSONArray("pending")?.objects()?.firstOrNull { it.optString("state") == "pending" }
                ?: return null
            WorkDecision(id, request.getString("id"), request.getString("tool"),
                request.getJSONObject("arguments").toString(2))
        }
        "awaiting_input" -> {
            val request = task.optJSONObject("pending_mcp") ?: return null
            val contract = request.optJSONObject("continuation") ?: return null
            if (request.has("approved_inputs")) return null
            WorkDecision(id, request.getString("operation_id"), request.optString("original_tool"),
                task.optJSONObject("question")?.optString("message").orEmpty(), contract.toString())
        }
        "review", "blocked", "interrupted" -> {
            val op = task.optJSONArray("operations")?.objects()?.firstOrNull { it.optString("state") == "unknown" }
                ?: return null
            WorkDecision(id, op.getString("id"), op.optString("tool"), op.optString("summary"), verify = true)
        }
        else -> null
    }
}

@Composable
internal fun ChoiceSheet(show: Boolean, dismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    GlassBottomSheet(
        show = show, backdrop = currentGlassOverlayBackdrop(),
        progressiveBlur = LocalAppearanceSettings.current.progressiveBlurEnabled,
        title = stringResource(R.string.ask_question_awaiting), onDismissRequest = dismiss,
    ) { padding ->
        Column(Modifier.fillMaxWidth().padding(padding).imePadding().heightIn(max = 560.dp)
            .verticalScroll(rememberScrollState()).padding(bottom = 12.dp), content = content)
    }
}

@Composable
internal fun WorkDecisionSheet(decision: WorkDecision, onResume: (String, String) -> Unit, autoOpen: Boolean = true) {
    key(decision.taskId, decision.requestId) {
        val context = LocalContext.current
        val scope = rememberCoroutineScope()
        val colors = MiuixTheme.colorScheme
        var show by rememberSaveable { mutableStateOf(autoOpen) }
        var submitted by remember { mutableStateOf(false) }
        var error by remember { mutableStateOf("") }
        var reply by remember { mutableStateOf("{}") }
        val busy = decision.taskId in WorkActions.inFlight
        fun submit(allow: Boolean) {
            if (submitted || !WorkActions.acquire(decision.taskId)) return
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                    val resume = withContext(Dispatchers.IO) {
                        val store = WorkStore.open(context)
                        if (decision.verify) {
                            val task = WorkReview.confirmOutcome(store, decision.taskId, decision.requestId)
                            task.optJSONArray("operations")?.objects()?.none { it.optString("state") == "unknown" } == true
                        } else if (decision.contract == null) {
                            WorkReview.approve(store, decision.taskId, decision.requestId, allow, expectedPending = true)
                            allow
                        } else {
                            WorkReview.submitMcpInput(store, decision.taskId, reply, decision.requestId)
                            true
                        }
                    }
                    submitted = true
                    show = false
                    if (resume) onResume(decision.taskId, context.getString(if (decision.verify) R.string.outcome_resume else R.string.choice_resume))
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (failure: Exception) {
                    error = failure.message ?: context.getString(R.string.work_expired)
                } finally {
                    WorkActions.release(decision.taskId)
                }
            }
        }
        if (!show && !submitted) {
            Box(if (autoOpen) Modifier.fillMaxSize().safeDrawingPadding().padding(bottom = 96.dp)
                else Modifier.fillMaxWidth(), contentAlignment = Alignment.BottomCenter) {
                Text(stringResource(R.string.ask_question_awaiting) + "  ↑", color = colors.onPrimary,
                    modifier = Modifier.background(colors.primary, RoundedCornerShape(22.dp))
                        .clickable { show = true }.padding(horizontal = 18.dp, vertical = 12.dp))
            }
        }
        ChoiceSheet(show, { if (!busy) show = false }) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(decision.tool, color = colors.onSurface, fontSize = 17.sp)
                SelectionContainer {
                    Text(decision.details, fontSize = 13.sp, fontFamily = FontFamily.Monospace,
                        modifier = Modifier.fillMaxWidth().background(colors.surfaceContainer,
                            RoundedCornerShape(12.dp)).padding(12.dp))
                }
                if (decision.contract != null) {
                    val fields = remember(decision) { JSONObject(decision.contract).getJSONObject("input_fields") }
                    fields.keys().asSequence().toList().forEach { field ->
                        val options = fields.optJSONObject(field)?.optJSONArray("enum")
                        if (options != null) {
                            Text(field)
                            for (i in 0 until options.length()) {
                                val value = options.get(i)
                                val input = runCatching { JSONObject(reply) }.getOrDefault(JSONObject())
                                WorkButton((if (input.has(field) && input.opt(field) == value) "✓  " else "") + value, !busy) {
                                    reply = input.put(field, value).toString()
                                }
                            }
                        }
                    }
                    WorkField(stringResource(R.string.choice_input, fields.keys().asSequence().joinToString()), reply, { reply = it })
                } else {
                    Text(stringResource(if (decision.verify) R.string.outcome_hint else R.string.choice_limit), color = colors.onSurfaceVariantSummary, fontSize = 13.sp)
                }
                if (error.isNotEmpty()) Text(error, color = StatusError)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (decision.verify) WorkButton(stringResource(R.string.outcome_later), !busy) { show = false }
                    else if (decision.contract == null) WorkButton(stringResource(R.string.choice_deny), !busy) { submit(false) }
                    WorkButton(stringResource(if (decision.verify) R.string.outcome_confirm else if (decision.contract == null) R.string.choice_allow else R.string.ask_question_submit),
                        !busy) { submit(true) }
                }
            }
        }
    }
}
