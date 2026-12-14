package io.github.mangi.eta.agent.work

import io.github.mangi.eta.agent.model.provider.AgentModelClient
import org.json.JSONObject

/** Recognize a small shell grammar, never a command prefix. This does not grant permissions. */
internal object TerminalRecovery {
    private val separators = Regex("[;|\\n]")
    private val unsafe = Regex("""[&<>`$\\(){}!#]""")
    private val findFlags = setOf("-name", "-iname", "-path", "-ipath", "-type", "-maxdepth",
        "-mindepth", "-size", "-mtime", "-print", "-print0", "-o", "-a", "-not", "-xdev", "-mount")
    private val simple = setOf("pwd", "ls", "stat", "cat", "head", "tail", "wc", "du", "df",
        "id", "uname", "whoami", "ps", "getprop", "readlink", "realpath", "echo", "which")
    private val nullRedirect = Regex("""(?:^|\s)2>/dev/null(?=\s|$)""")

    fun readOnly(args: JSONObject): Boolean {
        if (!standalone(args)) return false
        val command = args.optString("command")
        if (command.isBlank() || command.any { it == '\r' || it == '\u0000' }) return false
        return command.split(separators).all { part ->
            val text = part.replace(nullRedirect, " ").trim()
            if (text.matches(Regex("""echo +"[^"$`\\]*""" + '"'))) return@all true
            if (unsafe.containsMatchIn(text) || text.contains("''") || text.contains("\"\"")) return@all false
            val words = text.split(Regex("\\s+"))
            val name = words.first()
            if (name !in simple && name != "find") return@all false
            words.drop(1).all tokenCheck@{ word ->
                val token = word.removeSurrounding("'").removeSurrounding("\"")
                if ('\'' in token || '"' in token || token.contains('~')) return@tokenCheck false
                if (name != "find") return@tokenCheck true
                if (token.startsWith("-")) token in findFlags
                else !token.contains('*') && !token.contains('?') && !token.contains('[') || token != word
            }
        }
    }

    // Only trust a complete legacy summary that matches the stored argument digest.
    fun recoverReads(task: JSONObject) {
        task.optJSONArray("operations")?.objects()?.forEach { op ->
            if (op.optString("state") != "unknown" || op.optString("tool") != "terminal") return@forEach
            val raw = op.optString("summary")
            if (WorkStore.sha256(raw) != op.optString("arguments_hash")) return@forEach
            val args = runCatching { JSONObject(raw) }.getOrNull() ?: return@forEach
            if (readOnly(args)) op.put("state", "failed").put("verification_read", true)
        }
    }

    private fun standalone(args: JSONObject) = args.optString("action", "exec") == "exec" &&
        args.optString("session_id").isBlank()

    // A single HTTPS download can retry into a fresh temporary file. Compound scripts,
    // uploads, credentials, custom headers and arbitrary output paths are left untouched.
    private val download = Regex("""curl +(-[fsSL]+ +)?-o +([A-Za-z0-9_./-]+) +(https://[A-Za-z0-9_./%-]+)""")
    private val downloadLast = Regex("""curl +(-[fsSL]+ +)?(https://[A-Za-z0-9_./%-]+) +-o +([A-Za-z0-9_./-]+)""")

    fun checkedDownload(command: String): String? {
        val first = download.matchEntire(command.trim())
        val match = first ?: downloadLast.matchEntire(command.trim()) ?: return null
        val path = match.groupValues[if (first != null) 2 else 3]
        val url = match.groupValues[if (first != null) 3 else 2]
        if (path.startsWith("-") || path.endsWith("/") || ".." in path.split("/") ||
            path.startsWith("/dev/") || path.startsWith("/proc/") || path.startsWith("/sys/")) return null
        val verify = if (path.endsWith(".zip", true)) "unzip -tqq \"\$tmp\" && " else ""
        return "test ! -d '$path' && test ! -L '$path' || exit 1; " +
            "tmp=\$(mktemp '$path.XXXXXX') || exit 1; trap 'rm -f \"\$tmp\"' EXIT; " +
            "for attempt in 1 2; do curl -q -fsSL --proto '=https' -o \"\$tmp\" '$url' && " +
            "test -s \"\$tmp\" && " + verify + "mv -f \"\$tmp\" '$path' && exit 0; done; exit 1"
    }

    fun execute(call: AgentModelClient.ToolCall, args: JSONObject, executor: AgentModelClient.ToolExecutor,
                jobsEnabled: Boolean): AgentModelClient.ToolResult {
        if (call.name != "terminal" || !standalone(args)) return executor.execute(call)
        val checked = if (!jobsEnabled) null else checkedDownload(args.optString("command"))
        val effective = if (checked == null) args else JSONObject(args.toString()).put("command", checked)
        val direct = call.copy(argumentsJson = effective.toString())
        val timeout = args.optLong("timeout_ms", 30_000)
        if (!jobsEnabled || timeout <= 60_000) return executor.execute(direct)
        fun job(params: JSONObject) = executor.execute(call.copy(name = "terminal_job", argumentsJson = params.toString()))
        val start = job(JSONObject(effective.toString()).put("action", "start"))
        val info = JSONObject(start.content)
        if (info.optString("code") in setOf("BACKGROUND_UNAVAILABLE", "BACKGROUND_START_NOT_ALLOWED", "TOOL_DISABLED"))
            return executor.execute(direct)
        if (!info.optBoolean("ok")) return start
        val id = info.getString("job_id")
        fun params(action: String) = JSONObject().put("action", action).put("job_id", id)
        val deadline = System.nanoTime() + (timeout.coerceAtMost(3_600_000) + 5_000) * 1_000_000
        fun uncertain() = start.copy(content = JSONObject().put("ok", false).put("job_id", id)
            .put("code", "ACTION_OUTCOME_UNKNOWN").put("message", "后台命令状态未确认，先查询 job_id，不要重复启动").toString())
        while (System.nanoTime() < deadline) {
            val state = JSONObject(job(params("wait").put("wait_ms", 10_000)).content)
            if (!state.optBoolean("ok")) return uncertain()
            if (state.optBoolean("running")) continue
            val result = job(params("read"))
            val output = JSONObject(result.content)
            if (!output.optBoolean("ok")) return uncertain()
            val timedOut = state.optString("status") == "timed_out"
            if (!timedOut && state.isNull("exit_code")) return uncertain()
            return result.copy(content = output.put("tool", "terminal").put("action", "exec")
                .put("ok", !timedOut && state.optInt("exit_code", -1) == 0)
                .put("timed_out", timedOut).put("exit_code", state.optInt("exit_code", -2)).toString())
        }
        return uncertain()
    }
}
