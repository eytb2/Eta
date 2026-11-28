package io.github.mangi.eta.ui.markdown

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import io.github.mangi.eta.ui.model.findMatchRanges

/**
 * 会话内关键字高亮（搜索跳转 / 页内查找）。
 *
 * 用 CompositionLocal 传递查询词，Markdown 渲染树无需逐层转发参数；
 * 文档解析缓存以 (content, inlineStyle) 为键，高亮只在渲染出口叠加，
 * 因此开关查找不会触发任何重新解析。
 */
internal val LocalMarkdownHighlightQuery: ProvidableCompositionLocal<String> = compositionLocalOf { "" }

/**
 * 当前消息是否为查找/跳转的目标消息。
 *
 * 目标消息内的所有命中用强调色，其余消息的命中用弱底色，
 * 以此标出「上下跳转」当前停在哪条消息，而不依赖易错的消息内命中序号。
 */
internal val LocalMarkdownHighlightActive: ProvidableCompositionLocal<Boolean> = compositionLocalOf { false }

/** 高亮配色。弱底色保证所有命中可见，强调色标出当前目标消息。 */
internal data class MarkdownHighlightColors(
    val background: Color,
    val activeBackground: Color,
    val activeText: Color,
)

internal val LocalMarkdownHighlightColors: ProvidableCompositionLocal<MarkdownHighlightColors?> =
    compositionLocalOf { null }

/**
 * 纯文本（工具命令、结果摘要等不走 Markdown 渲染树的出口）共用的高亮包装。
 * 未开启查找时原样返回，不额外分配 AnnotatedString。
 */
@Composable
internal fun rememberHighlightedText(text: String): AnnotatedString {
    val query = LocalMarkdownHighlightQuery.current
    val colors = LocalMarkdownHighlightColors.current
    val active = LocalMarkdownHighlightActive.current
    return remember(text, query, colors, active) {
        if (query.isEmpty() || colors == null) {
            AnnotatedString(text)
        } else {
            AnnotatedString(text).applyMarkdownHighlight(query, colors, active)
        }
    }
}

/** 在已排版的 AnnotatedString 上叠加关键字高亮；保留原有全部 span。 */
internal fun AnnotatedString.applyMarkdownHighlight(
    query: String,
    colors: MarkdownHighlightColors,
    active: Boolean,
): AnnotatedString {
    if (query.isEmpty()) return this
    val ranges = findMatchRanges(text, query)
    if (ranges.isEmpty()) return this
    val source = this
    val span = if (active) {
        SpanStyle(background = colors.activeBackground, color = colors.activeText)
    } else {
        SpanStyle(background = colors.background)
    }
    return buildAnnotatedString {
        append(source.text)
        source.spanStyles.forEach { item -> addStyle(item.item, item.start, item.end) }
        ranges.forEach { range ->
            val start = range.first.coerceIn(0, source.length)
            val end = (range.last + 1).coerceIn(start, source.length)
            if (end > start) addStyle(span, start, end)
        }
    }
}
