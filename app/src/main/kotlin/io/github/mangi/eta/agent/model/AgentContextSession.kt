package io.github.mangi.eta.agent.model

import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.model.provider.AgentModelFailure
import io.github.mangi.eta.agent.model.provider.AgentProviderClient
import io.github.mangi.eta.agent.runtime.AgentRunController
import io.github.mangi.eta.agent.runtime.ipc.AgentEvent

/** 管理可替换的模型上下文；持久快照先提交，运行 transcript 始终追加。 */
internal class AgentContextSession(
    private val config: AgentModelClient.ModelConfig,
    private val messages: MutableList<AgentMessage>,
    private val systemCount: Int,
    private val operationId: String,
    private val provider: AgentProviderClient,
    private val runController: AgentRunController,
    private val sensitiveIds: () -> Set<String>,
    private val onEvent: (AgentEvent) -> Unit,
    private val onContextSnapshot: (AgentContextSnapshot) -> Unit,
    private val transcriptSize: () -> Int = { 0 },
    private val roleplay: Boolean = false,
    private val mainToolsProvider: () -> List<AgentToolDefinition> = ::emptyList,
    private val mainSessionId: String = operationId,
    private val messageProjector: ((List<AgentMessage>) -> List<AgentMessage>)? = null,
    private val enableCacheReuse: Boolean = false,
    private val subagentsDigestProvider: (() -> String)? = null,
) {
    private val contextWindow = config.knownContextWindow
    private var inputTokens: Int? = null
    private var compacted = false
    private var consumedSupplementCount = 0
    private var consumedUserTurns = (systemCount until messages.size).sumOf { index ->
        when (val message = messages[index]) {
            is AgentMessage.User -> 1
            is AgentMessage.Assistant -> message.summaryMeta?.compactedUserTurns ?: 0
            is AgentMessage.System,
            is AgentMessage.ToolResult,
            -> 0
        }
    }
    private var committedSnapshot: AgentContextSnapshot? = null

    fun snapshot(): AgentContextSnapshot? = committedSnapshot

    fun observeInputTokens(tokens: Int?) {
        inputTokens = tokens?.takeIf { it >= 0 }
    }

    fun userAppended() {
        consumedUserTurns++
        consumedSupplementCount++
    }

    private fun publishSnapshot(candidate: List<AgentMessage> = messages) {
        if (!compacted) return
        val snapshot = createSnapshot(candidate)
        snapshot.encode()
        onContextSnapshot(snapshot)
        committedSnapshot = snapshot
    }

    private fun createSnapshot(candidate: List<AgentMessage>): AgentContextSnapshot {
        val history = durableHistory(candidate)
        return AgentContextSnapshot(
            operationId = operationId,
            messages = history,
            coveredUserTurns = history.sumOf { it.compactedUserTurns },
            consumedUserTurns = consumedUserTurns,
            consumedSupplementCount = consumedSupplementCount,
            consumedTranscriptMessages = transcriptSize(),
        )
    }

    fun compact(force: Boolean = false, final: Boolean = false, allowEmergencyPrune: Boolean = false) {
        val before = inputTokens
        if (SignedToolContext.hasPendingResponse(messages)) {
            if (force) {
                throw SignedToolContext.compactionFailure(messages)
            }
            return
        }
        val triggerLimit = minOf((contextWindow ?: Int.MAX_VALUE) * TRIGGER_RATIO, MAX_TRIGGER_TOKENS.toDouble())
        if (!force && (!config.autoCompactionEnabled || contextWindow == null || before == null ||
                before < triggerLimit)
        ) {
            try {
                publishSnapshot()
            } catch (failure: Exception) {
                runController.throwIfCancelled()
                if (!final) throw failure
                committedSnapshot = createSnapshot(messages)
                onEvent(
                    AgentEvent.ContextCompaction(
                        operationId,
                        "failed",
                        before,
                        reasonCode = "CONTEXT_CHECKPOINT_FAILED",
                    ),
                )
            }
            return
        }
        val operation = java.util.UUID.randomUUID().toString()
        onEvent(AgentEvent.ContextCompaction(operation, AgentEvent.ContextCompaction.PHASE_STARTED, before))
        try {
            val outcome = AgentContextCompactor(
                config = config,
                provider = provider,
                controller = runController,
                roleplay = roleplay,
                mainTools = mainToolsProvider(),
                mainSessionId = mainSessionId,
                messageProjector = messageProjector,
                enableCacheReuse = enableCacheReuse,
                subagentsDigestProvider = subagentsDigestProvider,
            ).compactWithOutcome(
                messages,
                systemCount,
                sensitiveIds(),
            )
            val candidate = outcome.messages
            runController.throwIfCancelled()
            val wasCompacted = compacted
            compacted = true
            try {
                publishSnapshot(candidate)
            } catch (failure: Exception) {
                compacted = wasCompacted
                throw failure
            }
            messages.clear()
            messages.addAll(candidate)
            inputTokens = null
            onEvent(
                AgentEvent.ContextCompaction(
                    operationId = operation,
                    phase = AgentEvent.ContextCompaction.PHASE_COMPLETED,
                    tokensBefore = before,
                    usage = outcome.usage,
                    archiveId = outcome.archiveId,
                ),
            )
        } catch (failure: Exception) {
            runController.throwIfCancelled()
            if (allowEmergencyPrune && !final) {
                // 紧急截断兜底：仅用于 CONTEXT_OVERFLOW 的强制恢复链路。此时模型摘要请求若依然失败，
                // 绝不能死守原始上下文抛出异常导致会话永久死锁，退化为滑动窗口折叠旧历史。
                // 手动压缩（compactOnly）不在此列：摘要无效必须如实上报，不能静默销毁历史。
                val emergencyCandidate = tryEmergencyPrune()
                if (emergencyCandidate != null) {
                    val wasCompacted = compacted
                    compacted = true
                    try {
                        publishSnapshot(emergencyCandidate)
                    } catch (e: Throwable) {
                        compacted = wasCompacted
                        throw failure
                    }
                    messages.clear()
                    messages.addAll(emergencyCandidate)
                    inputTokens = null
                    onEvent(
                        AgentEvent.ContextCompaction(
                            operationId = operation,
                            phase = AgentEvent.ContextCompaction.PHASE_COMPLETED,
                            tokensBefore = before,
                            archiveId = "emergency-fold",
                        ),
                    )
                    return
                }
            }
            onEvent(
                AgentEvent.ContextCompaction(
                    operation,
                    "failed",
                    before,
                    reasonCode = (failure as? AgentModelFailure)?.code ?: "CONTEXT_SUMMARY_FAILED",
                ),
            )
            if (!final) throw failure
            // 已完成的回答仍成功交付；完整快照随终态 outbox 保存，不依赖先前检查点写入成功。
            committedSnapshot = createSnapshot(messages)
        }
    }

    private fun tryEmergencyPrune(): List<AgentMessage>? {
        val history = messages.subList(systemCount, messages.size).toList()
        val latestUser = history.indexOfLast {
            it is AgentMessage.User && !it.isTransientObservation
        }
        val end = (history.size downTo 1).firstOrNull { AgentContextCompactor.canSplit(history, it) } ?: return null
        val protectedUser = history.getOrNull(latestUser)?.takeIf { latestUser < end }
        val foldedSlice = history.take(end)
        val covered = foldedSlice.sumOf { message ->
            ((message as? AgentMessage.Assistant)?.summaryMeta?.compactedUserTurns ?: 0) +
                if (message is AgentMessage.User && !message.isTransientObservation) 1 else 0
        }
        val archiveHeader = "[Eta 紧急滑动窗口压缩 · 归档 emergency-fold：由于历史会话超出模型上下文容量上限且模型摘要未能生成，系统已自动折叠早期历史步骤（包含此前约 $covered 轮交互及历史工具原始输出）以恢复会话。]\n"

        val result = buildList {
            for (index in 0 until systemCount) add(messages[index])
            add(
                AgentMessage.assistant(
                    content = archiveHeader,
                    summaryMeta = AgentCompactionSummaryMeta(
                        archiveId = "emergency-fold",
                        compactedUserTurns = covered,
                        summaryThroughUserTurn = covered + if (protectedUser != null) 1 else 0,
                    ),
                ),
            )
            protectedUser?.let(::add)
            history.drop(end).forEach { message ->
                // 折叠改变了前缀；旧原生回放项与思考签名不再代表同一份 Provider 上下文。
                add(
                    when (message) {
                        is AgentMessage.Assistant -> message.withoutReplayState()
                        is AgentMessage.User -> if (message.isRunStart) message.copy(isRunStart = false) else message
                        is AgentMessage.System,
                        is AgentMessage.ToolResult,
                        -> message
                    },
                )
            }
        }
        val sensitive = sensitiveIds()
        val reduced = AgentConversationCodec.encodedSize(AgentConversationCodec.transcript(result, 0, sensitive)) <
            AgentConversationCodec.encodedSize(AgentConversationCodec.transcript(messages, 0, sensitive))
        return if (reduced) result else null
    }

    private fun durableHistory(source: List<AgentMessage>): List<AgentModelClient.ConversationMessage> {
        val durable = source.subList(systemCount, source.size)
            .filterNot { it is AgentMessage.User && it.isTransientObservation }
        return AgentConversationCodec.transcript(durable, 0, sensitiveIds())
    }

    private companion object {
        const val TRIGGER_RATIO = 0.85
        const val MAX_TRIGGER_TOKENS = 120_000
    }
}
