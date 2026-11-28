package io.github.mangi.eta.agent.subagent

import io.github.mangi.eta.agent.model.AgentConversationCodec
import io.github.mangi.eta.agent.model.AgentToolBatchRecovery
import io.github.mangi.eta.agent.work.WorkStore
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

internal class SubagentPersistence(directory: File) {
    private val store = WorkStore(directory)
    private fun key(conversation: String) = "subagents-" + WorkStore.sha256(conversation)
    fun load(conversation: String): List<SubagentSessionStore.Entry> {
        val data = store.get(key(conversation)) ?: return emptyList()
        val entries = data.optJSONArray("entries") ?: return emptyList()
        return (0 until entries.length()).map { i ->
            val item = entries.getJSONObject(i)
            val p = item.getJSONObject("profile")
            fun strings(name: String): List<String> = p.optJSONArray(name)?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty()
            val profile = SubagentProfile(
                name = p.getString("name"), summary = p.optString("summary"), whenToUse = p.optString("when"),
                toolHighlights = strings("highlights"), roleInstruction = p.getString("role"),
                allowWriteFilesAndTerminal = p.optBoolean("write"), builtin = p.optBoolean("builtin"), override = p.optBoolean("override"),
                explicitTools = if (p.has("explicit")) strings("explicit").toSet() else null,
                disallowedTools = strings("disallowed").toSet(), filePath = p.optString("file").ifBlank { null },
            )
            SubagentSessionStore.Entry(item.getString("id"), profile,
                history = AgentToolBatchRecovery.completeInterrupted(AgentConversationCodec.decodeTranscript(item.optString("history"))))
        }
    }
    fun save(conversation: String, entries: List<SubagentSessionStore.Entry>) {
        val array = JSONArray()
        entries.forEach { entry ->
            val p = entry.profile
            val profile = JSONObject().put("name", p.name).put("summary", p.summary).put("when", p.whenToUse)
                .put("highlights", JSONArray(p.toolHighlights)).put("role", p.roleInstruction).put("write", p.allowWriteFilesAndTerminal)
                .put("builtin", p.builtin).put("override", p.override).put("disallowed", JSONArray(p.disallowedTools.toList()))
                .put("file", p.filePath.orEmpty())
            p.explicitTools?.let { profile.put("explicit", JSONArray(it.toList())) }
            array.put(JSONObject().put("id", entry.subagentId).put("profile", profile)
                .put("history", AgentConversationCodec.encodeTranscriptForStorage(entry.history)))
        }
        store.put(key(conversation), JSONObject().put("entries", array))
    }
    fun clear(conversation: String) = store.put(key(conversation), JSONObject().put("entries", JSONArray()))
}
