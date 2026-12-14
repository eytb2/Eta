package io.github.mangi.eta.agent.work

import io.github.mangi.eta.agent.tool.AgentPlanStep
import io.github.mangi.eta.agent.tool.AgentPlanTool
import org.json.JSONObject
import java.nio.file.Files
import java.nio.file.attribute.BasicFileAttributes

/** Only the selected record retains evidence, messages and file changes. Call from IO. */
internal class WorkIndex(private val store: WorkStore) {
    data class Row(val item: JSONObject, val summary: WorkDiagnostics.Summary, val steps: List<AgentPlanStep>)
    private data class Stamp(val key: Any?, val modified: java.nio.file.attribute.FileTime, val size: Long)
    private data class Entry(val stamp: Stamp, val row: Row)
    private val cache = mutableMapOf<String, Entry>()

    @Synchronized
    fun scan(): List<Row> {
        val files = store.directory.listFiles()?.filter { it.name.startsWith("task-") && it.extension == "json" }
            ?: error("无法读取任务目录")
        cache.keys.retainAll(files.map { it.nameWithoutExtension }.toSet())
        return files.mapNotNull { file ->
            val id = file.nameWithoutExtension
            val attrs = try {
                Files.readAttributes(file.toPath(), BasicFileAttributes::class.java)
            } catch (_: java.nio.file.NoSuchFileException) { return@mapNotNull null }
            val stamp = Stamp(attrs.fileKey(), attrs.lastModifiedTime(), attrs.size())
            cache[id]?.takeIf { it.stamp == stamp }?.row ?: run {
                val task = readRecord(id) ?: return@mapNotNull null
                val brief = JSONObject().put("id", id).put("state", task.optString("state"))
                    .put("goal", task.optString("goal").take(32_000)).put("updated_at", task.optLong("updated_at"))
                val summary = WorkDiagnostics.summarize(task)
                brief.put("conversation", task.optString("conversation"))
                    .put("has_choice", summary.unknown > 0 || task.optString("state") == "awaiting_approval" ||
                        task.optString("state") == "awaiting_input" && task.has("pending_mcp"))
                val steps = AgentPlanTool.parse(JSONObject().put("plan", task.optJSONArray("steps")))?.plan.orEmpty()
                Row(brief, summary, steps).also { cache[id] = Entry(stamp, it) }
            }
        }.sortedByDescending { it.item.optLong("updated_at") }
    }

    fun detail(id: String): JSONObject? = readRecord(id)?.let { WorkReview.reconcileTask(store, it) }

    fun readRecord(id: String): JSONObject? {
        val task = try {
            store.get(id)?.also { require(it.getString("id") == id) }
        } catch (_: Exception) {
            return JSONObject().put("id", id).put("goal", "任务记录损坏，原文件已保留").put("state", "corrupt")
        } ?: return null
        TerminalRecovery.recoverReads(task)
        return task
    }
}
