package io.github.mangi.eta.ui.model

import androidx.compose.runtime.Immutable

@Immutable
data class ConversationPaneUiState(
    val conversations: List<ConversationSummaryUi>,
    val selectedConversationId: String?,
    val searchQuery: String,
    /** 已归档会话（主列表隐藏，侧栏底部"已归档"区展示）。 */
    val archivedConversations: List<ConversationSummaryUi> = emptyList(),
    /** 搜索进行中：用于区分"还没搜完"与"确实没有匹配"，避免空态提前闪现。 */
    val isSearching: Boolean = false,
    val projects: List<ProjectSummaryUi> = emptyList(),
    val activeProjectId: String? = null,
)

@Immutable
data class ProjectSummaryUi(
    val id: String,
    val name: String,
    val workingDirLabel: String? = null,
    val hasInstructions: Boolean = false,
    val conversationCount: Int = 0,
)

@Immutable
data class ConversationSummaryUi(
    val id: String,
    val title: String,
    val preview: String,
    val timeLabel: String,
    val updatedAtMillis: Long = 0L,
    val mode: ConversationModeUi,
    val isPinned: Boolean = false,
    val isActiveRun: Boolean = false,
    val runStatus: String? = null,
    /** 已归档：主列表隐藏，仅在"已归档"区展示。 */
    val isArchived: Boolean = false,
    val characterName: String? = null,
    val characterAvatarPath: String? = null,
    /**
     * 搜索时的命中片段，按消息顺序排列；非搜索态为空。
     * 侧栏据此直接展示关键字前后文，点击首条可定位到对应消息。
     */
    val searchSnippets: List<SearchMatchSnippet> = emptyList(),
    val projectId: String? = null,
    val projectName: String? = null,
)

@Immutable
enum class ConversationModeUi {
    Chat,
    PhoneAgent,
    Terminal,
    Automation,
}

/** 长按"会话信息"的统计展示。 */
@Immutable
data class ConversationStatsUi(
    val messageCount: Int,
    val inputTokens: Long,
    val outputTokens: Long,
    val createdAtMillis: Long,
    val updatedAtMillis: Long,
)
