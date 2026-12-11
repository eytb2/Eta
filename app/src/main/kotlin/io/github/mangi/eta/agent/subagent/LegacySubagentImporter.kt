package io.github.mangi.eta.agent.subagent

import android.content.Context
import androidx.room.withTransaction
import io.github.mangi.eta.agent.model.AgentConversationCodec
import io.github.mangi.eta.agent.model.AgentToolBatchRecovery
import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.work.WorkStore
import io.github.mangi.eta.core.AndroidAgentLogger
import io.github.mangi.eta.data.db.EtaDatabase
import io.github.mangi.eta.data.db.SubagentSessionEntity
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.runBlocking
import org.json.JSONObject

/**
 * 旧文件版子智能体会话的一次性只读导入器。
 *
 * 旧实现把会话写在 `noBackupFilesDir/subagent-contexts/subagents-<sha256(scope)>.json`，
 * 文件名只有会话哈希、没有明文 key，因此只能从已知持久会话枚举后重新计算文件名；
 * 无法匹配的旧文件保留为待恢复档案，不猜测 key。Room v36 是唯一写入权威，源文件只归档不删除。
 */
internal object LegacySubagentImporter {
    const val DIRECTORY_NAME = "subagent-contexts"

    data class DecodedEntry(
        val subagentId: String,
        val readonly: Boolean,
        val forked: Boolean,
        val history: List<AgentModelClient.ConversationMessage>,
    )

    data class ImportReport(
        val imported: Int = 0,
        val skippedExisting: Int = 0,
        val corruptedFiles: Int = 0,
    )

    private val importedOnce = AtomicBoolean(false)

    fun fileNameFor(sessionScopeKey: String): String =
        "subagents-" + WorkStore.sha256(sessionScopeKey) + ".json"

    /** 进程内只跑一次；数据库迁移完成后由 Runtime 侧触发，不依赖 UI 打开面板。 */
    fun importOnce(context: Context) {
        if (!importedOnce.compareAndSet(false, true)) return
        runCatching {
            runBlocking {
                val knownScopes = EtaDatabase.get(context).conversationDao()
                    .conversationIdentities()
                    .map { it.id }
                importKnownScopes(context, knownScopes)
            }
        }.onFailure { err ->
            importedOnce.set(false)
            AndroidAgentLogger.warn("Legacy subagent import failed: type=${err.javaClass.simpleName}")
        }
    }

    /**
     * 仅对 [sessionScopeKeys] 对应的旧文件导入；其他文件保留原位等待后续恢复。
     * 判重使用确定性 (scope, id) 主键：已有行一律保留，不覆盖更新数据。
     */
    fun importKnownScopes(
        context: Context,
        sessionScopeKeys: Collection<String>,
        directory: File = File(context.noBackupFilesDir, DIRECTORY_NAME),
    ): ImportReport {
        if (sessionScopeKeys.isEmpty() || !directory.isDirectory) return ImportReport()
        var imported = 0
        var skipped = 0
        var corrupted = 0
        for (scope in sessionScopeKeys.toSet()) {
            if (scope.isBlank()) continue
            val file = File(directory, fileNameFor(scope))
            if (!file.isFile) continue
            val entries = try {
                decode(JSONObject(file.readText()))
            } catch (err: Throwable) {
                corrupted++
                AndroidAgentLogger.warn("Legacy subagent file corrupt: type=${err.javaClass.simpleName}")
                continue
            }
            if (entries.isEmpty()) continue
            val result = importEntries(context, scope, entries)
            imported += result.first
            skipped += result.second
        }
        return ImportReport(imported = imported, skippedExisting = skipped, corruptedFiles = corrupted)
    }

    /** 解码旧文件的 `entries` 数组；损坏项向上抛出，由调用方隔离。 */
    fun decode(root: JSONObject): List<DecodedEntry> {
        val entries = root.optJSONArray("entries") ?: return emptyList()
        return (0 until entries.length()).mapNotNull { index ->
            val item = entries.optJSONObject(index) ?: return@mapNotNull null
            val id = item.optString("id").trim()
            if (id.isEmpty()) return@mapNotNull null
            val profile = item.optJSONObject("profile")
            // 旧 role/summary 只作为历史内容，不迁移为新的 system 指令；权限只能保持或收紧。
            val writable = profile?.optBoolean("write", false) ?: false
            val history = AgentToolBatchRecovery.completeInterrupted(
                AgentConversationCodec.decodeTranscript(item.optString("history")),
            )
            DecodedEntry(
                subagentId = id,
                readonly = !writable,
                forked = false,
                history = history,
            )
        }
    }

    private fun importEntries(
        context: Context,
        scope: String,
        entries: List<DecodedEntry>,
    ): Pair<Int, Int> {
        val database = EtaDatabase.get(context)
        val dao = database.subagentSessionDao()
        var imported = 0
        var skipped = 0
        runBlocking {
            database.withTransaction {
                for (entry in entries) {
                    val existing = dao.findRow(scope, entry.subagentId)
                    if (existing != null) {
                        skipped++
                        continue
                    }
                    dao.upsert(
                        SubagentSessionEntity(
                            id = SubagentSessionEntity.composeId(scope, entry.subagentId),
                            sessionScopeKey = scope,
                            subagentId = entry.subagentId,
                            conversationId = null,
                            description = "",
                            prompt = "",
                            readonlyMode = entry.readonly,
                            forkedContext = entry.forked,
                            // 旧运行标记没有有效 owner：按 failed + interrupted 停止原因导入，不猜仍在运行。
                            status = SubagentActivitySnapshot.STATUS_FAILED,
                            stopReason = STOP_LEGACY_IMPORT,
                            transcriptJson = AgentConversationCodec.encodeTranscriptForStorage(entry.history),
                            createdAt = System.currentTimeMillis(),
                            updatedAt = System.currentTimeMillis(),
                        ),
                    )
                    imported++
                }
            }
        }
        return imported to skipped
    }

    const val STOP_LEGACY_IMPORT = "interrupted"
}
