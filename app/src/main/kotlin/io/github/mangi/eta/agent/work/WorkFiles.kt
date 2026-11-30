package io.github.mangi.eta.agent.work

import io.github.mangi.eta.agent.model.provider.AgentModelClient
import org.json.JSONObject

internal object WorkFiles {
    /** Captures the full bounded UTF-8 text using fixed revision pagination. */
    fun read(path: String, env: String, identity: String? = null, cwd: String? = null, invoke: (String, JSONObject) -> AgentModelClient.ToolResult): JSONObject {
        val args = JSONObject().put("path", path).put("environment", env)
        identity?.let { args.put("identity", it) }; cwd?.let { args.put("cwd", it) }
        val envelope = JSONObject(invoke("stat_file", args).content)
        val stat = envelope.optJSONObject("file") ?: envelope
        if (!envelope.optBoolean("ok")) {
            require(stat.optString("code") in setOf("FILE_NOT_FOUND", "NOT_FOUND")) { "无法读取文件元数据：${stat.optString("code")}" }
            return JSONObject().put("exists", false).put("path", if (path.startsWith('/')) ProjectInstructions.normalize(path) else ProjectInstructions.normalize("${cwd ?: error("新文件需要工作目录")}/$path")).put("content", "")
        }
        require(stat.optString("kind", stat.optString("type")) == "file") { "只支持普通文本文件的可回退修改" }
        require(stat.getLong("size_bytes") <= 512 * 1024) { "快照仅支持 512 KiB 内文件" }
        val revision = stat.getString("revision")
        val canonical = stat.getString("path")
        val text = StringBuilder()
        var offset = 0L
        while (true) {
            val chunk = JSONObject(invoke("read_file", JSONObject(args.toString()).put("path", canonical).put("expected_revision", revision)
                .put("offset_bytes", offset).put("max_bytes", 16000).put("max_lines", 2000)).content)
            require(chunk.optBoolean("ok")) { "文件快照读取失败：${chunk.optString("code")}" }
            text.append(chunk.getString("content"))
            val next = chunk.getLong("next_offset_bytes")
            if (!chunk.optBoolean("truncated")) break
            require(next > offset && text.toString().toByteArray().size <= 512 * 1024) { "文件续读未推进" }
            offset = next
        }
        require(text.toString().toByteArray().size.toLong() == stat.getLong("size_bytes")) { "文件不是可无损还原的 UTF-8 文本" }
        return JSONObject().put("exists", true).put("path", canonical).put("revision", revision)
            .put("content", text.toString()).put("sha256", WorkStore.sha256(text.toString()))
    }
}
