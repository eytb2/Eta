package io.github.mangi.eta.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.mangi.eta.agent.work.*
import io.github.mangi.eta.agent.terminal.UnifiedDiff
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun WorkCenterDialog(onDismiss: () -> Unit, onResume: (String, String) -> Unit) {
    val context = LocalContext.current
    val store = remember { WorkStore.open(context) }
    val scope = rememberCoroutineScope()
    val colors = MiuixTheme.colorScheme
    var tasks by remember { mutableStateOf(emptyList<JSONObject>()) }
    var schedules by remember { mutableStateOf(emptyList<JSONObject>()) }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf("") }
    var diff by remember { mutableStateOf<String?>(null) }
    var confirmDelete by rememberSaveable { mutableStateOf<String?>(null) }
    var reply by rememberSaveable { mutableStateOf("") }
    val config = remember { store.settings() }
    var root by rememberSaveable { mutableStateOf(config.optString("project_root")) }
    var environment by rememberSaveable { mutableStateOf(config.optString("project_environment", "linux")) }
    var restricted by rememberSaveable { mutableStateOf(config.optBoolean("restricted")) }
    var readOnly by rememberSaveable { mutableStateOf(config.optBoolean("read_only")) }
    var history by rememberSaveable { mutableStateOf(config.optBoolean("project_history")) }
    var rounds by rememberSaveable { mutableStateOf(config.optLong("max_rounds").toString()) }
    var tokens by rememberSaveable { mutableStateOf(config.optLong("max_tokens").toString()) }
    var seconds by rememberSaveable { mutableStateOf(config.optLong("max_seconds").toString()) }
    var repeats by rememberSaveable { mutableStateOf(config.optInt("repeat_limit", 4).toString()) }
    suspend fun refresh() = withContext(Dispatchers.IO) {
        val loaded = WorkReview.reconcileStale(store)
        val plans = store.get("automations")?.optJSONArray("items")?.objects().orEmpty()
        withContext(Dispatchers.Main) { tasks = loaded; schedules = plans }
    }
    fun action(block: () -> Unit) {
        if (busy) return
        scope.launch {
            busy = true
            notice = ""
            try { withContext(Dispatchers.IO) { block() }; refresh() }
            catch (failure: Exception) { notice = failure.message ?: "操作失败" }
            finally { busy = false }
        }
    }
    LaunchedEffect(Unit) { try { refresh() } catch (failure: Exception) { notice = failure.message.orEmpty() } }
    Dialog(onDismissRequest = { if (!busy) onDismiss() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxWidth(.96f).fillMaxHeight(.92f).background(colors.surface, RoundedCornerShape(20.dp)).padding(16.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("任务中心", fontSize = 20.sp, color = colors.onSurface)
                WorkButton("关闭", !busy, onDismiss)
            }
            if (notice.isNotBlank()) Text(notice, color = colors.primary, modifier = Modifier.padding(vertical = 8.dp))
            if (busy) Text("正在处理…", color = colors.onSurfaceVariantSummary)
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val task = tasks.firstOrNull { it.optString("id") == selected }
                if (task == null) {
                    Text("项目与执行边界", color = colors.onSurface)
                    WorkField("项目绝对路径（例如 /workspace/my-project）", root, { if (root.isBlank() && it.isNotBlank()) restricted = true; root = it })
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        WorkButton(if (environment == "android") "✓ Android" else "Android", !busy) { environment = "android" }
                        WorkButton(if (environment == "linux") "✓ Linux" else "Linux", !busy) { environment = "linux" }
                    }
                    WorkButton(if (restricted) "✓ 限制在此项目；其他操作逐项批准" else "使用已授权的全局工具权限", !busy) { restricted = !restricted; if (!restricted) readOnly = false }
                    if (restricted) Text("项目文件会检查路径；批准任意 Shell 命令可能访问项目外，这不是操作系统沙箱。", color = colors.onSurfaceVariantSummary)
                    WorkButton(if (readOnly) "✓ 项目只读（不运行任意命令）" else "项目可读写", !busy) { readOnly = !readOnly; if (readOnly) restricted = true }
                    WorkButton(if (history) "✓ 允许项目检索已逐一授权的会话历史" else "只检索当前会话任务", !busy) { history = !history }
                    Text("预算在请求/工具边界检查；0 为不限。不估算未报告的用量。", color = colors.onSurfaceVariantSummary)
                    WorkField("模型请求数（含子任务）", rounds, { rounds = it }, numeric = true)
                    WorkField("已报告 Token 总量", tokens, { tokens = it }, numeric = true)
                    WorkField("执行秒数", seconds, { seconds = it }, numeric = true)
                    WorkField("连续相同调用/结果的停止阈值", repeats, { repeats = it }, numeric = true)
                    WorkButton("保存项目与预算", !busy) { action {
                        val path = root.trim()
                        require(path.isBlank() || (ProjectInstructions.normalize(path) != "/" && path.length <= 4096)) { "请选择有效的项目绝对路径" }
                        require(!restricted || path.isNotBlank()) { "受限模式需要先绑定项目" }
                        fun number(text: String, max: Long): Long = (text.toLongOrNull() ?: error("预算需要非负整数")).also { require(it in 0..max) }
                        store.configure(JSONObject(store.settings().toString()).put("project_root", if (path.isBlank()) "" else ProjectInstructions.normalize(path))
                            .put("project_environment", environment).put("restricted", restricted).put("read_only", readOnly).put("project_history", history)
                            .put("max_rounds", number(rounds, 100000)).put("max_tokens", number(tokens, Long.MAX_VALUE))
                            .put("max_seconds", number(seconds, 604800)).put("repeat_limit", number(repeats, 100)))
                    } }
                    Text("最近任务（显示前 30 项，共 ${tasks.size} 项）", color = colors.onSurface)
                    tasks.take(30).forEach { item ->
                        WorkButton("${stateLabel(item.optString("state"))} · ${item.optString("goal").take(100)}", !busy) { selected = item.getString("id"); diff = null; reply = "" }
                    }
                    if (tasks.isEmpty()) Text("发起新任务后会自动保存步骤、证据与等待状态。", color = colors.onSurfaceVariantSummary)
                    if (schedules.isNotEmpty()) Text("定时与事件任务", color = colors.onSurface)
                    schedules.forEach { plan ->
                        Text("${plan.optString("goal")}\n${plan.optString("state")} · ${if (plan.optString("event_package").isNotBlank()) plan.optString("event_package") + " 通知：" + plan.optString("event_keyword") else java.util.Date(plan.optLong("due_at")).toString()}\n${plan.optString("last_result")}", color = colors.onSurface)
                        Text("启用后使用此处项目权限和当前模型；Android 可能延后调度，失败/待审批不会自动重试。", color = colors.onSurfaceVariantSummary)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            WorkButton("启用", !busy && plan.optString("state") !in setOf("running", "uncertain")) { action { WorkAutomation.enable(context, plan.getString("id")) } }
                            WorkButton("取消", !busy) { action { WorkAutomation.cancel(context, plan.getString("id")) } }
                        }
                    }
                } else {
                    WorkButton("返回列表", !busy) { selected = null; diff = null }
                    SelectionContainer { Text(task.optString("goal"), color = colors.onSurface) }
                    Text("${stateLabel(task.optString("state"))}\n${task.optString("project_root")}\n${task.optString("workspace_root")}\n${task.optString("last_error")}", color = colors.onSurfaceVariantSummary)
                    val active = task.optString("state") in setOf("running", "reviewing")
                    if (task.optString("project_root").isNotBlank()) {
                        val grantKey = WorkStore.sha256("${task.optString("project_environment")}:${task.optString("project_root")}")
                        val granted = store.settings().optJSONObject("history_grants")?.optJSONArray(grantKey)?.let { a -> (0 until a.length()).any { a.optString(it) == task.optString("conversation") } } == true
                        WorkButton(if (granted) "撤回本项目对此会话历史的授权" else "允许本项目检索此会话的完整脱敏历史", !busy) {
                            action { WorkReview.grantHistory(store, task, !granted) }
                        }
                    }
                    val mcp = task.optJSONObject("pending_mcp")
                    val contract = mcp?.optJSONObject("continuation")
                    task.optJSONArray("steps")?.objects()?.forEach { step -> Text("${step.optString("status")} · ${step.optString("step")}\n${step.optString("criteria")}", color = colors.onSurface) }
                    val sources = task.optJSONArray("instruction_sources")?.objects().orEmpty()
                    if (sources.isNotEmpty()) Text("项目规则：\n" + sources.joinToString("\n") { it.optString("path") }, color = colors.onSurfaceVariantSummary)
                    task.optJSONObject("question")?.let { question ->
                        Text("等待用户输入", color = colors.primary)
                        SelectionContainer { Text(question.toString(2), color = colors.onSurface) }
                    }
                    task.getJSONArray("pending").objects().filter { it.optString("state") in setOf("pending", "approved") }.forEach { pending ->
                        Text("精确授权 · ${pending.optString("tool")} · ${pending.optString("state")}", color = colors.primary)
                        SelectionContainer { Text(pending.optJSONObject("arguments")?.toString(2).orEmpty(), color = colors.onSurface, fontFamily = FontFamily.Monospace) }
                        Text("批准后十分钟内仅允许执行一次；批准本身不执行。", color = colors.onSurfaceVariantSummary)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            WorkButton("批准一次", !busy && pending.optString("state") == "pending") { action { WorkReview.approve(store, task.getString("id"), pending.getString("id"), true) } }
                            WorkButton("拒绝", !busy) { action { WorkReview.approve(store, task.getString("id"), pending.getString("id"), false) } }
                        }
                    }
                    contract?.optJSONObject("input_fields")?.let { fields ->
                        fields.keys().asSequence().toList().forEach { key ->
                            val options = fields.optJSONObject(key)?.optJSONArray("enum")
                            if (options != null) {
                                Text("远程输入 · $key（请明确选择）", color = colors.onSurface)
                                for (i in 0 until options.length().coerceAtMost(20)) {
                                    WorkButton(options.get(i).toString(), !busy) {
                                        val input = runCatching { JSONObject(reply) }.getOrDefault(JSONObject())
                                        input.put(key, options.get(i)); reply = input.toString()
                                    }
                                }
                            }
                        }
                        Text("远程输入以 JSON 提交；服务器固定参数不可修改，未知续接接口不会自动重放。", color = colors.onSurfaceVariantSummary)
                    }
                    task.optJSONArray("operations")?.objects()?.filter { it.optString("state") in setOf("unknown", "waiting_input") }?.forEach { op ->
                        Text("结果未知 · ${op.optString("tool")}\n${op.optString("summary")}", color = colors.primary)
                        Text("请先从实际文件/目标应用核实结果。此按钮只记录人工确认，不重放操作。", color = colors.onSurfaceVariantSummary)
                        WorkButton("我已核实此操作", !busy && !active) { action {
                            store.update(task.getString("id")) { record -> record.getJSONArray("operations").objects().first { it.getString("id") == op.getString("id") }
                                .put("state", "reconciled").put("reconciled_by_user_at", System.currentTimeMillis())
                                if (record.optJSONObject("pending_mcp")?.optString("operation_id") == op.getString("id")) { record.remove("pending_mcp"); record.remove("question") }
                            }
                        } }
                    }
                    task.getJSONArray("changes").objects().forEach { change ->
                        Text("${change.optString("path")} · ${change.optString("status")}", color = colors.onSurface)
                        if (change.optString("status") == "applying") WorkButton("读取实际文件状态后审阅", !busy && !active) {
                            action { WorkReview.observeCurrent(context, task.getString("id"), change.getString("key")) }
                        }
                        WorkButton("查看差异", !busy) { action {
                            val before = store.content(task.getString("id"), change.getString("before_hash"))
                            val after = store.content(task.getString("id"), change.getString("after_hash"))
                            val text = UnifiedDiff.compute(before, after)?.diff ?: "内容未变化"
                            scope.launch { diff = text }
                        } }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            WorkButton("接受此文件", !busy && !active) { action { WorkReview.acceptOrRollback(context, task.getString("id"), change.getString("key"), false) } }
                            WorkButton("撤销此文件", !busy && !active) { action { WorkReview.acceptOrRollback(context, task.getString("id"), change.getString("key"), true) } }
                        }
                    }
                    diff?.let { SelectionContainer { Text(it, color = colors.onSurface, fontFamily = FontFamily.Monospace) } }
                    WorkField("补充说明/问题回答（可留空继续）", reply, { reply = it })
                    WorkButton("继续任务", !busy && !active && task.optString("state") !in setOf("completed", "corrupt")) {
                        if (mcp != null && contract != null) action {
                            WorkReview.submitMcpInput(store, task.getString("id"), reply)
                            scope.launch { onResume(task.getString("id"), "我已在任务中心提交远程输入，请严格按服务器续接合同及已提交值继续。"); onDismiss() }
                        } else { onResume(task.getString("id"), reply); onDismiss() }
                    }
                    WorkButton("人工验收完成", !busy && !active) { action { WorkReview.acceptTask(store, task.getString("id")) } }
                    WorkButton(if (confirmDelete == task.getString("id")) "再次点击确认删除记录和快照（项目文件保留）" else "删除任务记录和快照", !busy && !active) {
                        if (confirmDelete != task.getString("id")) confirmDelete = task.getString("id")
                        else action { store.erase(task.getString("id")); scope.launch { selected = null; confirmDelete = null } }
                    }
                    Text("文件撤销会校验当前版本，后续编辑不会被覆盖。外部操作不提供伪造的自动回滚。", color = colors.onSurfaceVariantSummary)
                }
                WorkButton("刷新", !busy) { action {} }
                Spacer(Modifier.height(12.dp))
            }
        }
    }
}

@Composable
private fun WorkField(label: String, value: String, onChange: (String) -> Unit, numeric: Boolean = false) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, color = MiuixTheme.colorScheme.onSurfaceVariantSummary, fontSize = 13.sp)
        BasicTextField(value, onValueChange = { if (!numeric || it.all(Char::isDigit)) onChange(it) },
            modifier = Modifier.fillMaxWidth().background(MiuixTheme.colorScheme.surfaceContainer, RoundedCornerShape(8.dp)).padding(12.dp),
            textStyle = TextStyle(color = MiuixTheme.colorScheme.onSurface, fontSize = 14.sp), maxLines = if (numeric) 1 else 4)
    }
}
@Composable
private fun WorkButton(label: String, enabled: Boolean = true, onClick: () -> Unit) {
    Box(Modifier.heightIn(min = 44.dp).background(MiuixTheme.colorScheme.surfaceContainer, RoundedCornerShape(10.dp))
        .clickable(enabled = enabled, onClick = onClick).padding(12.dp)) {
        Text(label, color = if (enabled) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurfaceVariantSummary, fontSize = 14.sp)
    }
}
private fun stateLabel(state: String): String = when (state) {
    "running" -> "执行中"; "awaiting_input" -> "等待输入"; "awaiting_approval" -> "等待授权"; "blocked" -> "需要处理"
    "interrupted" -> "执行中断"; "review" -> "待验收"; "completed" -> "已完成"; else -> state
}
