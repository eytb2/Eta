package io.github.mangi.eta.agent.work

import org.json.JSONArray
import org.json.JSONObject

/** Reads through the selected namespace. No host-side traversal of a Linux rootfs. */
internal object ProjectInstructions {
    data class Loaded(val text: String, val sources: JSONArray, val truncated: Boolean)
    fun load(root: String, cwd: String, read: (String) -> String?, maxBytes: Int = 32 * 1024): Loaded {
        require(root.startsWith('/') && root != "/" && root.length <= 4096)
        val cleanRoot = normalize(root)
        val cleanCwd = normalize(cwd)
        require(within(cleanRoot, cleanCwd)) { "工作目录不在项目内" }
        val directories = mutableListOf(cleanRoot)
        var current = cleanRoot
        cleanCwd.removePrefix(cleanRoot).trim('/').split('/').filter { it.isNotEmpty() }.forEach { part ->
            current += "/$part"; directories += current
        }
        val result = StringBuilder()
        val sources = JSONArray()
        var remaining = maxBytes
        var truncated = false
        for (directory in directories) {
            val entry = listOf("AGENTS.override.md", "AGENTS.md").firstNotNullOfOrNull { name ->
                read("$directory/$name")?.takeIf { it.isNotBlank() }?.let { name to it }
            } ?: continue
            val header = "\n<project-instructions source=\"$directory/${entry.first}\">\n"
            val tail = "\n</project-instructions>\n"
            val available = (remaining - header.toByteArray().size - tail.toByteArray().size).coerceAtLeast(0)
            var content = entry.second
            val bytes = content.toByteArray(Charsets.UTF_8)
            if (bytes.size > available) {
                var end = available
                while (end > 0 && (bytes[end].toInt() and 0xc0) == 0x80) end--
                content = bytes.copyOf(end).toString(Charsets.UTF_8)
                truncated = true
            }
            sources.put(JSONObject().put("path", "$directory/${entry.first}").put("truncated", content.length < entry.second.length))
            if (available == 0) { truncated = true; break }
            result.append(header).append(content).append(tail)
            remaining -= (header + content + tail).toByteArray().size
            if (remaining <= 0) break
        }
        return Loaded(result.toString(), sources, truncated)
    }
    fun normalize(path: String): String {
        require(path.startsWith('/') && '\u0000' !in path && '\n' !in path) { "需要有效绝对路径" }
        val pieces = mutableListOf<String>()
        path.split('/').forEach { when (it) { "", "." -> Unit; ".." -> if (pieces.isNotEmpty()) pieces.removeAt(pieces.lastIndex); else -> pieces += it } }
        return "/" + pieces.joinToString("/")
    }
    fun within(root: String, path: String): Boolean = path == root || path.startsWith(root.trimEnd('/') + "/")
}
