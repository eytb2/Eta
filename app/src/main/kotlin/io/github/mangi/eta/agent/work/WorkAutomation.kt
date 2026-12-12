package io.github.mangi.eta.agent.work

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.PersistableBundle
import io.github.mangi.eta.agent.runtime.AgentExecutionService
import io.github.mangi.eta.agent.runtime.ipc.AgentRuntimeClient
import io.github.mangi.eta.agent.runtime.ipc.AgentRuntimeWire
import io.github.mangi.eta.core.AndroidAgentLogger
import io.github.mangi.eta.data.repository.RuntimeConfigRepository
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.Future

/** User-enabled, persisted and inexact Android jobs. Never replays an interrupted write automatically. */
internal object WorkAutomation {
    private const val HOST = "work-automation-host"
    private val notifications = java.util.concurrent.ThreadPoolExecutor(1, 1, 30, java.util.concurrent.TimeUnit.SECONDS,
        java.util.concurrent.ArrayBlockingQueue(64), java.util.concurrent.ThreadFactory { work -> Thread(work, "eta-work-events").apply { isDaemon = true } }, java.util.concurrent.ThreadPoolExecutor.DiscardPolicy()).apply { allowCoreThreadTimeOut(true) }
    fun enqueueNotification(context: Context, packageName: String, text: String, postedAt: Long) {
        notifications.execute { runCatching { notification(context.applicationContext, packageName, text, postedAt) } }
    }
    private fun jobId(id: String): Int = 0x51000000 or (id.hashCode() and 0x00ffffff)
    fun enable(context: Context, id: String, expectedState: String? = null) {
        val store = WorkStore.open(context)
        val item = store.get("automations")?.getJSONArray("items")?.objects()?.firstOrNull { it.optString("id") == id } ?: error("计划不存在")
        require(item.optString("state") !in setOf("running", "uncertain")) { "该计划仍在运行或结果不确定，请先核实" }
        val config = runBlocking { RuntimeConfigRepository.currentRuntimeConfig() } ?: error("请先配置模型")
        check(AgentExecutionService.acquire(context, HOST) { pauseAll(context) }) { "无法启动自动任务前台服务" }
        val policy = WorkSession.policyKey(store.settings())
        store.mutate("automations") { data ->
            data.getJSONArray("items").objects().first { it.optString("id") == id }
                .also { check(it.optString("state") == (expectedState ?: item.optString("state"))) { "计划状态已变化，请刷新" } }
                .put("state", "enabled").put("project_policy", policy)
                .put("model_id", config.model).put("provider_id", config.providerId)
                .put("model_endpoint", WorkStore.sha256(config.baseUrl)).put("enabled_at", System.currentTimeMillis())
        }
        if (item.optString("event_package").isNotBlank()) {
            if (!io.github.mangi.eta.agent.device.AgentNotificationHistoryService.isEnabled(context)) {
                cancel(context, id); error("请先授予通知访问权限")
            }
        } else try { schedule(context, id) } catch (failure: Exception) { cancel(context, id); throw failure }
    }
    fun cancel(context: Context, id: String, expectedState: String? = null) {
        WorkStore.open(context).mutate("automations") { data ->
            data.getJSONArray("items").objects().first { it.optString("id") == id }
                .also { check(expectedState == null || it.optString("state") == expectedState) { "计划状态已变化，请刷新" } }
                .put("state", "cancelled")
        }
        context.getSystemService(JobScheduler::class.java).cancel(jobId(id))
        releaseIfIdle(context)
    }
    private fun pauseAll(context: Context) {
        val store = WorkStore.open(context)
        store.mutate("automations") { data -> data.optJSONArray("items")?.objects()?.filter { it.optString("state") == "enabled" }?.forEach {
            it.put("state", "paused"); context.getSystemService(JobScheduler::class.java).cancel(jobId(it.getString("id")))
        } }
    }
    fun schedule(context: Context, id: String, immediate: Boolean = false) {
        val item = WorkStore.open(context).get("automations")!!.getJSONArray("items").objects().first { it.getString("id") == id }
        if (item.optString("state") != "enabled") return
        val delay = if (immediate) 0L else (item.optLong("due_at") - System.currentTimeMillis()).coerceAtLeast(0)
        val extras = PersistableBundle().apply { putString("schedule_id", id) }
        val existing = context.getSystemService(JobScheduler::class.java).getPendingJob(jobId(id))
        require(existing == null || existing.extras.getString("schedule_id") == id) { "任务编号冲突，请重新提议" }
        val job = JobInfo.Builder(jobId(id), ComponentName(context, WorkAutomationJob::class.java))
            .setExtras(extras).setMinimumLatency(delay).setPersisted(true)
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).build()
        check(context.getSystemService(JobScheduler::class.java).schedule(job) == JobScheduler.RESULT_SUCCESS) { "Android 未接纳定时任务" }
    }
    fun notification(context: Context, packageName: String, text: String, postedAt: Long) {
        val store = WorkStore.open(context)
        val triggered = mutableListOf<String>()
        store.mutate("automations") { data -> data.optJSONArray("items")?.objects()?.forEach { item ->
            if (item.optString("state") == "enabled" && item.optString("event_package") == packageName &&
                text.contains(item.optString("event_keyword"), ignoreCase = true) &&
                postedAt > item.optLong("enabled_at") &&
                System.currentTimeMillis() - item.optLong("last_trigger_at") >= item.optLong("repeat_minutes", 15).coerceAtLeast(15) * 60_000) {
                item.put("last_trigger_at", System.currentTimeMillis()); triggered += item.getString("id")
            }
        } }
        triggered.forEach { schedule(context, it, immediate = true) }
    }
    fun releaseIfIdle(context: Context) {
        val items = WorkStore.open(context).get("automations")?.optJSONArray("items")?.objects().orEmpty()
        if (items.none { it.optString("state") in setOf("enabled", "running") }) AgentExecutionService.release(HOST)
    }
}

class WorkAutomationJob : JobService() {
    private val executor = Executors.newSingleThreadExecutor()
    private class RunningJob {
        @Volatile var future: Future<*>? = null
        @Volatile var runId: String? = null
        @Volatile var stopped = false
    }
    private val running = java.util.concurrent.ConcurrentHashMap<Int, RunningJob>()
    override fun onStartJob(params: JobParameters): Boolean {
        val id = params.extras.getString("schedule_id") ?: return false
        val execution = RunningJob()
        if (running.putIfAbsent(params.jobId, execution) != null) return false
        execution.future = executor.submit {
            val store = WorkStore.open(this)
            var claimed = false
            try {
                var selected: JSONObject? = null
                val currentPolicy = WorkSession.policyKey(store.settings())
                store.mutate("automations") { data ->
                    val item = data.getJSONArray("items").objects().firstOrNull { it.optString("id") == id } ?: return@mutate
                    if (item.optString("state") != "enabled") return@mutate
                    require(item.optString("project_policy") == currentPolicy) { "项目权限已变化，需要重新启用计划" }
                    item.put("state", "running"); selected = JSONObject(item.toString()); claimed = true
                }
                val item = selected ?: return@submit
                val config = runBlocking {
                    val provider = io.github.mangi.eta.data.repository.ProviderRepository.providerById(item.getString("provider_id"))
                        ?.takeIf { it.isEnabled } ?: error("模型提供商已停用")
                    val model = provider.models.firstOrNull { it.modelId == item.getString("model_id") && it.isEnabled } ?: error("计划模型已不可用")
                    RuntimeConfigRepository.buildRuntimeConfig(provider, model)
                }
                require(WorkStore.sha256(config.baseUrl) == item.optString("model_endpoint")) { "模型服务地址变化，请重新启用计划" }
                val requestId = "automation-${UUID.randomUUID()}"
                if (execution.stopped || Thread.currentThread().isInterrupted) throw java.util.concurrent.CancellationException("Android 已停止此任务")
                execution.runId = requestId
                val request = AgentRuntimeWire.RunRequest(requestId, item.getString("goal"), config, emptyList(),
                    modelSessionId = item.getString("conversation"))
                val result = AgentRuntimeClient(this, AndroidAgentLogger).run(request) {}
                val taskState = store.list().firstOrNull { it.optString("run_id") == requestId }?.optString("state")
                store.mutate("automations") { data ->
                    val current = data.getJSONArray("items").objects().first { it.getString("id") == id }
                    if (current.optString("state") != "running") return@mutate
                    current.put("last_run_id", requestId).put("last_result", if (result.ok) "completed" else result.error.orEmpty().take(500))
                    // Failure is never automatically retried: the tool may have executed before a disconnect.
                    if (result.ok && !execution.stopped && taskState == "completed") {
                        val minutes = current.optLong("repeat_minutes")
                        if (minutes > 0 || current.optString("event_package").isNotBlank()) {
                            current.put("state", "enabled").put("due_at", System.currentTimeMillis() + minutes.coerceAtLeast(15) * 60_000)
                        } else current.put("state", "completed")
                    } else current.put("state", if (result.ok) "needs_review" else "uncertain")
                }
                val next = store.get("automations")!!.getJSONArray("items").objects().first { it.getString("id") == id }
                if (next.optString("state") == "enabled" && next.optString("event_package").isBlank()) WorkAutomation.schedule(this, id)
            } catch (failure: Exception) {
                store.mutate("automations") { data -> data.optJSONArray("items")?.objects()?.firstOrNull { it.optString("id") == id }?.let {
                    if (it.optString("state") in setOf("running", "enabled"))
                        it.put("state", if (claimed) "uncertain" else "blocked").put("last_result", failure.message?.take(500).orEmpty())
                } }
            } finally {
                runCatching { WorkAutomation.releaseIfIdle(this) }
                running.remove(params.jobId, execution)
                if (!execution.stopped) jobFinished(params, false)
            }
        }
        return true
    }
    override fun onStopJob(params: JobParameters): Boolean {
        running.remove(params.jobId)?.let { execution ->
            execution.stopped = true
            execution.runId?.let { AgentRuntimeClient(this, AndroidAgentLogger).cancelRun(it) }
            execution.future?.cancel(true)
        }
        return false
    }
    override fun onDestroy() {
        running.values.forEach { execution ->
            execution.stopped = true
            execution.runId?.let { AgentRuntimeClient(this, AndroidAgentLogger).cancelRun(it) }
            execution.future?.cancel(true)
        }
        running.clear()
        executor.shutdownNow()
        super.onDestroy()
    }
}
