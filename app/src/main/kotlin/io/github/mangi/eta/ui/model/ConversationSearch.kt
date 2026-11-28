package io.github.mangi.eta.ui.model

import io.github.mangi.eta.agent.model.AgentFileReferencePromptCodec

/** notice 文案的兜底解析：没有注入本地化函数时用稳定状态码。 */
private val fallbackNoticeText: (SystemNoticeCode) -> String = { it.wireValue }

/**
 * 会话内容搜索：对完整消息流做大小写不敏感匹配。
 * 标题与预览的匹配由调用方负责；notice 文案由调用方按当前语言注入。
 */
internal fun AgentChatHomeUiState.contentMatches(
    query: String,
    noticeText: (SystemNoticeCode) -> String = fallbackNoticeText,
): Boolean {
    if (query.isBlank()) return true
    return messages.any { message -> message.matches(query, noticeText) }
}

/**
 * 会话内「查找」的命中序列：按消息出现顺序展开，同一消息内多处命中各占一项。
 * 命中口径与 [contentMatches] 完全一致，保证「列表说有」和「查找跳得到」不打架。
 */
internal fun collectSearchLocations(
    messages: List<AgentChatMessageUi>,
    query: String,
    noticeText: (SystemNoticeCode) -> String = fallbackNoticeText,
): List<SearchMatchLocation> {
    if (query.isBlank()) return emptyList()
    val locations = mutableListOf<SearchMatchLocation>()
    messages.forEach { message ->
        repeat(message.matchCount(query, noticeText)) { index ->
            locations += SearchMatchLocation(message.id, index)
        }
    }
    return locations
}

/**
 * 已加载会话的命中片段：按消息顺序取前若干条，供侧栏直接展示关键字前后文。
 * 一条消息只取首个命中，避免同一段话在侧栏刷屏。
 */
internal fun AgentChatHomeUiState.matchSnippets(
    query: String,
    noticeText: (SystemNoticeCode) -> String = fallbackNoticeText,
    limit: Int = MAX_SNIPPETS_PER_CONVERSATION,
): List<SearchMatchSnippet> {
    if (query.isBlank()) return emptyList()
    val snippets = mutableListOf<SearchMatchSnippet>()
    for (message in messages) {
        if (snippets.size >= limit) break
        message.firstSnippet(query, noticeText)?.let { snippets += it }
    }
    return snippets
}

/** 单条消息的命中处数量；与 [matches] 的判定口径一一对应。 */
internal fun AgentChatMessageUi.matchCount(
    query: String,
    noticeText: (SystemNoticeCode) -> String = fallbackNoticeText,
): Int = searchableTexts(noticeText).sumOf { (text, _) -> findMatchRanges(text, query).size }

/** 单条消息的首个命中片段；无命中返回 null。 */
internal fun AgentChatMessageUi.firstSnippet(
    query: String,
    noticeText: (SystemNoticeCode) -> String = fallbackNoticeText,
): SearchMatchSnippet? {
    searchableTexts(noticeText).forEach { (text, label) ->
        snippetAround(text = text, query = query, messageId = id, label = label)?.let { return it }
    }
    return null
}

private fun AgentChatMessageUi.matches(
    query: String,
    noticeText: (SystemNoticeCode) -> String,
): Boolean = searchableTexts(noticeText).any { (text, _) -> text.contains(query, ignoreCase = true) }

/**
 * 一条消息里所有可被搜索的文本及其来源标签。
 *
 * 用户消息解析出文件引用，让附件名与路径同样可搜（与改造前行为一致）；
 * 工具消息把工具名、命令、参数摘要与结果摘要都算进去，命中时标注来源便于区分。
 */
private fun AgentChatMessageUi.searchableTexts(
    noticeText: (SystemNoticeCode) -> String,
): List<Pair<String, String?>> = when (this) {
    is UserMessageUi -> {
        val prompt = AgentFileReferencePromptCodec.parse(content)
        buildList {
            add(prompt.request to null)
            prompt.references.forEach { reference ->
                add(reference.displayName to null)
                add(reference.absolutePath to null)
            }
        }
    }

    is AgentMessageUi -> listOf(content to null)

    is ThinkingMessageUi -> listOf(content to null)

    is ToolActivityMessageUi -> buildList {
        add(toolName to toolName)
        command?.let { add(it to toolName) }
        add(argumentsSummary to toolName)
        resultSummary?.let { add(it to toolName) }
    }

    is ToolSummaryMessageUi -> tools.map { tool -> tool to null }

    is SystemNoticeMessageUi -> buildList {
        add(noticeText(code) to null)
        detail?.let { add(it to null) }
    }

    else -> emptyList()
}
