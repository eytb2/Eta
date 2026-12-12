package io.github.mangi.eta.agent.work

import android.content.Context
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.UUID

/** Private durable records. Never stores provider configuration, credentials or raw sensitive tool results. */
internal class WorkStore(val directory: File, private val now: () -> Long = System::currentTimeMillis) {
    init { check(directory.isDirectory || directory.mkdirs()) { "任务目录不可用" } }
    private fun <T> locked(block: () -> T): T = synchronized(lock) {
        RandomAccessFile(File(directory, ".lock"), "rw").use { handle -> handle.channel.lock().use { block() } }
    }
    private fun file(id: String): File {
        require(id.matches(Regex("[a-zA-Z0-9_-]{1,100}"))) { "任务标识无效" }
        return File(directory, "$id.json")
    }
    private fun read(file: File): JSONObject? = if (!file.exists() && !File(file.path + ".bak").exists()) null else {
        require(maxOf(file.length(), File(file.path + ".bak").length()) <= 2 * 1024 * 1024) { "任务记录超限" }
        JSONObject(AtomicFile(file).openRead().bufferedReader().use { it.readText() })
    }
    private fun save(file: File, value: JSONObject) {
        val bytes = value.toString().toByteArray()
        require(bytes.size <= 2 * 1024 * 1024) { "任务记录超限" }
        val atomic = AtomicFile(file)
        val output = atomic.startWrite()
        try { output.write(bytes); atomic.finishWrite(output) } catch (failure: Throwable) { atomic.failWrite(output); throw failure }
    }
    fun get(id: String): JSONObject? = locked { read(file(id)) }
    fun list(): List<JSONObject> = locked {
        directory.listFiles().orEmpty().filter { it.name.startsWith("task-") && it.extension == "json" }
            .map { record -> runCatching { read(record) ?: error("任务记录丢失") }.getOrElse {
                JSONObject().put("id", record.nameWithoutExtension).put("goal", "任务记录损坏，原文件已保留")
                    .put("state", "corrupt").put("conversation", "").put("updated_at", record.lastModified())
                    .put("steps", JSONArray()).put("evidence", JSONArray()).put("changes", JSONArray()).put("pending", JSONArray())
                    .put("last_error", "无法解析此任务；可先保留原文件，其他任务不受影响")
            } }.sortedByDescending { it.optLong("updated_at") }
    }
    fun update(id: String, change: (JSONObject) -> Unit): JSONObject = locked {
        val record = read(file(id)) ?: error("任务不存在")
        change(record); record.put("updated_at", now()); save(file(id), record); record
    }
    fun create(conversation: String, goal: String, runId: String): JSONObject = locked {
        require(goal.length <= 32_000) { "任务目标过长" }
        val records = directory.listFiles().orEmpty().filter { it.name.startsWith("task-") && it.extension == "json" }
        if (records.size >= 500) {
            val disposable = records.sortedBy { it.lastModified() }.firstOrNull { candidate ->
                runCatching { read(candidate)?.let { it.optString("state") == "completed" && it.optJSONArray("changes")?.length() == 0 } == true }.getOrDefault(false)
            }
            require(disposable != null) { "任务已达 500 项，请先在工具页的任务记录清理已结束记录" }
            disposable.delete()
        }
        val id = "task-${UUID.randomUUID()}"
        val record = JSONObject().put("id", id).put("conversation", conversation).put("goal", goal)
            .put("run_id", runId).put("state", "running").put("created_at", now()).put("updated_at", now())
            .put("steps", JSONArray()).put("evidence", JSONArray()).put("changes", JSONArray()).put("pending", JSONArray())
        save(file(id), record); record
    }
    fun mutate(id: String, initial: JSONObject = JSONObject(), change: (JSONObject) -> Unit): JSONObject = locked {
        val value = read(file(id)) ?: JSONObject(initial.toString())
        change(value); save(file(id), value); value
    }
    fun put(id: String, value: JSONObject) = locked { save(file(id), value) }
    fun settings(): JSONObject = locked { read(file("settings")) ?: JSONObject() }
    fun configure(value: JSONObject) = locked { save(file("settings"), value) }
    fun erase(id: String) = locked {
        val record = runCatching { read(file(id)) }.getOrNull() ?: JSONObject().put("state", "corrupt")
        require(record.optString("state") !in setOf("running", "reviewing", "scheduled")) { "运行中任务不能删除" }
        file(id).delete()
        File(directory, id).deleteRecursively()
    }
    fun blob(taskId: String, content: String): String = locked {
        file(taskId) // validate before creating a subdirectory
        val bytes = content.toByteArray(Charsets.UTF_8)
        require(bytes.size <= 512 * 1024) { "文件快照超过 512 KiB" }
        val dir = File(directory, taskId).apply { mkdirs() }
        val digest = sha256(bytes)
        val target = File(dir, digest)
        if (!target.exists()) {
            require(dir.listFiles().orEmpty().sumOf { it.length() } + bytes.size <= 16 * 1024 * 1024) { "任务快照已达 16 MiB" }
            val total = directory.listFiles().orEmpty().filter { it.isDirectory }.sumOf { dir -> dir.listFiles().orEmpty().sumOf { it.length() } }
            require(total + bytes.size <= 256L * 1024 * 1024 && directory.usableSpace >= bytes.size + 16L * 1024 * 1024) { "快照存储空间不足，请清理已完成任务后继续" }
            val atomic = AtomicFile(target)
            val output = atomic.startWrite()
            try { output.write(bytes); atomic.finishWrite(output) } catch (failure: Throwable) { atomic.failWrite(output); throw failure }
        }
        digest
    }
    fun content(taskId: String, digest: String): String {
        file(taskId); require(digest.matches(Regex("[a-f0-9]{64}")))
        val bytes = File(File(directory, taskId), digest).readBytes()
        check(sha256(bytes) == digest) { "文件快照校验失败" }
        return bytes.toString(Charsets.UTF_8)
    }
    companion object {
        private val lock = Any()
        fun open(context: Context) = WorkStore(File(context.noBackupFilesDir, "agent-work"))
        fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        fun sha256(text: String): String = sha256(text.toByteArray(Charsets.UTF_8))
    }
}

internal fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull { optJSONObject(it) }
