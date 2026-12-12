package io.github.mangi.eta.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.work.WorkIndex
import io.github.mangi.eta.agent.work.WorkStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.math.roundToInt

internal fun workOffset(fraction: Float, travel: Int) =
    (fraction.coerceIn(0f, 1f) * travel.coerceAtLeast(0)).roundToInt()

internal fun moveWindow(fraction: Float, delta: Float, travel: Int) =
    if (travel > 0) (fraction + delta / travel).coerceIn(0f, 1f) else fraction

internal fun currentPlan(rows: List<WorkIndex.Row>): ChatPlan {
    val latest = rows.firstOrNull { it.steps.isNotEmpty() } ?: return ChatPlan()
    return ChatPlan(latest.item.optString("goal").take(160), latest.steps)
}

internal class WorkWindowState {
    var plan by mutableStateOf(ChatPlan())
    var decision by mutableStateOf<WorkDecision?>(null)
    var open by mutableStateOf(false)
    var minimized by mutableStateOf(false)
    var docked by mutableStateOf(false)
}

@Composable
internal fun rememberWorkWindow(active: Boolean, conversation: String?): WorkWindowState {
    val state = rememberSaveable(saver = androidx.compose.runtime.saveable.listSaver<WorkWindowState, Boolean>(
        save = { listOf(it.open, it.minimized, it.docked) },
        restore = { WorkWindowState().apply { open = it[0]; minimized = it[1]; docked = it[2] } },
    )) { WorkWindowState() }
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(active, owner, conversation) {
        state.plan = ChatPlan()
        state.decision = null
        if (conversation.isNullOrBlank()) return@LaunchedEffect
        if (!active) return@LaunchedEffect
        val index = withContext(Dispatchers.IO) { WorkIndex(WorkStore.open(context)) }
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                val snapshot = withContext(Dispatchers.IO) {
                    runCatching {
                        val rows = index.scan().filter { it.item.optString("conversation") == conversation }
                        val plan = currentPlan(rows)
                        val choice = rows.firstOrNull()?.item?.takeIf { it.optBoolean("has_choice") }
                            ?.let { index.readRecord(it.getString("id")) }?.let(::workDecision)
                        plan to choice
                    }.getOrNull()
                }
                if (snapshot != null) {
                    state.plan = snapshot.first
                    state.decision = snapshot.second
                }
                delay(2_000)
            }
        }
    }
    return state
}

@Composable
internal fun WorkWindow(
    state: WorkWindowState,
    wide: Boolean,
) {
    val prefs = LocalContext.current.getSharedPreferences("task-window", 0)
    var x by remember { mutableFloatStateOf(prefs.getFloat("x", 1f)) }
    var y by remember { mutableFloatStateOf(prefs.getFloat("y", .1f)) }
    var large by rememberSaveable { mutableStateOf(false) }
    val colors = MiuixTheme.colorScheme
    val shape = RoundedCornerShape(18.dp)
    BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding().padding(top = 60.dp).padding(8.dp)) {
        if (state.minimized) {
            val avoidLeft = io.github.mangi.eta.agent.phone.display.VirtualDisplayBubble.onLeft
            Text(stringResource(R.string.plan_count, state.plan.done, state.plan.steps.size),
                color = colors.primary, fontSize = 14.sp,
                modifier = Modifier.align(if (avoidLeft) Alignment.TopEnd else Alignment.TopStart)
                    .shadow(5.dp, shape).clip(shape).background(colors.surface)
                    .clickable(onClickLabel = stringResource(R.string.work_restore)) { state.minimized = false }
                    .padding(14.dp))
            return@BoxWithConstraints
        }
        val dock = wide && state.docked
        val width = minOf(maxWidth, if (dock) 364.dp else if (large) 600.dp else minOf(400.dp, maxWidth * .91f))
        val height = if (dock) maxHeight else maxHeight * if (large) .94f else .67f
        val dx = with(androidx.compose.ui.platform.LocalDensity.current) { (maxWidth - width).roundToPx() }
        val dy = with(androidx.compose.ui.platform.LocalDensity.current) { (maxHeight - height).roundToPx() }
        Column(Modifier.offset { androidx.compose.ui.unit.IntOffset(
            if (dock) dx else workOffset(x, dx), if (dock) 0 else workOffset(y, dy)
        ) }.size(width, height).shadow(10.dp, shape).clip(shape).background(colors.surface)
            .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }) {
            Row(Modifier.fillMaxWidth().background(colors.surfaceContainer), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.plan_title), fontSize = 16.sp, color = colors.onSurface, maxLines = 1,
                    modifier = Modifier.weight(1f).pointerInput(dx, dy, dock) {
                        if (!dock) detectDragGestures(onDragEnd = {
                            prefs.edit().putFloat("x", x).putFloat("y", y).apply()
                        }) { change, delta ->
                            change.consume()
                            x = moveWindow(x, delta.x, dx)
                            y = moveWindow(y, delta.y, dy)
                        }
                    }.padding(12.dp))
                if (!dock) WindowButton(if (large) "↙" else "↗", R.string.work_resize) { large = !large }
                if (wide) WindowButton("◫", if (dock) R.string.work_float else R.string.work_dock) { state.docked = !dock }
                WindowButton("−", R.string.work_minimize) { state.minimized = true }
                WindowButton("×", R.string.work_close) { state.open = false }
            }
            AgentPlanPanel(state.plan)
        }
    }
}

@Composable
private fun WindowButton(symbol: String, label: Int, click: () -> Unit) {
    val title = stringResource(label)
    Box(Modifier.size(44.dp).semantics { contentDescription = title }.clickable(onClick = click),
        contentAlignment = Alignment.Center) {
        Text(symbol, fontSize = 21.sp, color = MiuixTheme.colorScheme.onSurface)
    }
}
