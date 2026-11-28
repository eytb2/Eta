package io.github.mangi.eta.ui.model

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle

/** 会话侧栏展示的一条命中：正文已裁成带前后文的片段，[matchStart]/[matchLength] 指向片段内的关键字。 */
@Immutable
data class SearchMatchSnippet(
    val messageId: String,
    /** 命中来源标签，例如「工具调用：terminal」；正文命中时为 null。 */
    val label: String? = null,
    val snippet: String,
    val matchStart: Int,
    val matchLength: Int,
)

/** 会话内「查找」的一处命中，按消息顺序排列供上下跳转。同一消息内多处命中各占一项。 */
@Immutable
internal data class SearchMatchLocation(
    val messageId: String,
    val matchIndex: Int,
)

/** 片段裁剪时在命中两侧保留的正文字符数：中文约两行手机宽度。 */
internal const val SNIPPET_CONTEXT_CHARS = 28

/** 单个会话最多保留的命中片段数：够认出是哪段内容，又不会让侧栏行高失控。 */
internal const val MAX_SNIPPETS_PER_CONVERSATION = 3

/**
 * 找出 [query] 在 [text] 中的所有不重叠命中区间（忽略大小写）。
 *
 * 逐字符比较而不用 String.lowercase()：土耳其语等区域设置下 lowercase 会改变字符数
 * （I → ı），导致返回的区间偏移与原文错位。
 */
internal fun findMatchRanges(text: String, query: String): List<IntRange> {
    if (query.isEmpty() || text.length < query.length) return emptyList()
    val ranges = mutableListOf<IntRange>()
    var index = 0
    while (index <= text.length - query.length) {
        if (text.regionMatches(index, query, 0, query.length, ignoreCase = true)) {
            ranges += index until index + query.length
            index += query.length
        } else {
            index++
        }
    }
    return ranges
}

/**
 * 在已裁好的窗口文本上生成片段。换行按等长空格折叠（1:1 替换），
 * 因此 [matchStart] 在折叠前后指向同一位置，无需重算偏移。
 */
internal fun snippetFromWindow(
    window: CharSequence,
    matchStart: Int,
    queryLength: Int,
    messageId: String = "",
    label: String? = null,
    hasLeading: Boolean = false,
    hasTrailing: Boolean = false,
): SearchMatchSnippet {
    val start = matchStart.coerceIn(0, (window.length - queryLength).coerceAtLeast(0))
    val end = (start + queryLength).coerceAtMost(window.length)
    val prefix = if (hasLeading) "…" else ""
    val suffix = if (hasTrailing) "…" else ""
    val body = buildString(end - start) {
        for (index in start until end) {
            val char = window[index]
            append(if (char == '\n' || char == '\r' || char == '\t') ' ' else char)
        }
    }
    return SearchMatchSnippet(
        messageId = messageId,
        label = label,
        snippet = prefix + body + suffix,
        matchStart = prefix.length,
        matchLength = end - start,
    )
}

/** 在完整正文上取首个命中并裁出带前后文的片段。 */
internal fun snippetAround(
    text: String,
    query: String,
    messageId: String = "",
    label: String? = null,
    contextChars: Int = SNIPPET_CONTEXT_CHARS,
): SearchMatchSnippet? {
    val matchStart = findMatchRanges(text, query).firstOrNull()?.first ?: return null
    val start = (matchStart - contextChars).coerceAtLeast(0)
    val end = (matchStart + query.length + contextChars).coerceAtMost(text.length)
    return snippetFromWindow(
        window = text.subSequence(start, end),
        matchStart = matchStart - start,
        queryLength = query.length,
        messageId = messageId,
        label = label,
        hasLeading = start > 0,
        hasTrailing = end < text.length,
    )
}

/** 在纯文本片段上标出所有命中处；非命中部分原样保留。 */
internal fun highlightedText(
    text: String,
    query: String,
    highlightBackground: Color,
    highlightTextColor: Color,
): AnnotatedString {
    val ranges = findMatchRanges(text, query)
    if (ranges.isEmpty()) return AnnotatedString(text)
    return buildAnnotatedString {
        var cursor = 0
        ranges.forEach { range ->
            if (range.first > cursor) append(text.substring(cursor, range.first))
            withStyle(SpanStyle(background = highlightBackground, color = highlightTextColor)) {
                append(text.substring(range.first, range.last + 1))
            }
            cursor = range.last + 1
        }
        if (cursor < text.length) append(text.substring(cursor))
    }
}

/** 直接给已带样式的片段叠加命中背景（侧栏片段的命中区间已知，不必再扫一遍）。 */
internal fun AnnotatedString.withHighlightRanges(
    ranges: List<IntRange>,
    highlightBackground: Color,
    highlightTextColor: Color,
): AnnotatedString {
    if (ranges.isEmpty()) return this
    val source = this
    return buildAnnotatedString {
        append(source.text)
        source.spanStyles.forEach { span -> addStyle(span.item, span.start, span.end) }
        ranges.forEach { range ->
            val start = range.first.coerceIn(0, source.length)
            val end = (range.last + 1).coerceIn(start, source.length)
            if (end > start) {
                addStyle(SpanStyle(background = highlightBackground, color = highlightTextColor), start, end)
            }
        }
    }
}

/**
 * 给已排版的 Markdown 正文叠加关键字高亮：保留原有全部 span，再追加命中处的背景色。
 * 命中区间基于渲染后的纯文本，与 Markdown 源码偏移无关。
 */
internal fun AnnotatedString.withQueryHighlight(
    query: String,
    highlightBackground: Color,
    highlightTextColor: Color,
): AnnotatedString {
    if (query.isEmpty()) return this
    return withHighlightRanges(findMatchRanges(text, query), highlightBackground, highlightTextColor)
}
