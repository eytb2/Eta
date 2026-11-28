package io.github.mangi.eta.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.mangi.eta.ui.model.SearchMatchSnippet
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 会话侧栏搜索结果的命中片段列表。
 *
 * 每条片段自带命中区间（[SearchMatchSnippet.matchStart]/[matchLength]），
 * 因此高亮不依赖当前查询词，切换排序或复用行时也不会错位。
 */
@Immutable
internal data class SearchSnippetColors(
    val text: Color,
    val highlightBackground: Color,
    val highlightText: Color,
    val label: Color,
)

@Composable
internal fun ConversationSearchSnippets(
    snippets: List<SearchMatchSnippet>,
    colors: SearchSnippetColors,
    modifier: Modifier = Modifier,
    onSnippetClick: (SearchMatchSnippet) -> Unit = {},
) {
    if (snippets.isEmpty()) return
    Column(modifier = modifier.fillMaxWidth().padding(top = 3.dp)) {
        snippets.forEach { snippet ->
            SearchSnippetRow(
                snippet = snippet,
                colors = colors,
                onClick = { onSnippetClick(snippet) },
            )
        }
    }
}

@Composable
private fun SearchSnippetRow(
    snippet: SearchMatchSnippet,
    colors: SearchSnippetColors,
    onClick: () -> Unit,
) {
    val highlighted = rememberHighlightedSnippet(snippet, colors)
    // 点击片段直达命中消息：整行可点，避免小目标难点中。
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(top = 2.dp),
    ) {
        // 命中来源（工具名）单独标注，避免与正文片段混成一行难以分辨。
        snippet.label?.let { label ->
            Text(
                text = label,
                style = MiuixTheme.textStyles.footnote1.copy(fontSize = 10.5.sp),
                color = colors.label,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            text = highlighted,
            style = MiuixTheme.textStyles.footnote1.copy(fontSize = 12.sp, lineHeight = 17.sp),
            color = colors.text,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 片段文本固定，按引用缓存即可；行复用时不重复构建 AnnotatedString。 */
@Composable
private fun rememberHighlightedSnippet(
    snippet: SearchMatchSnippet,
    colors: SearchSnippetColors,
): AnnotatedString = remember(snippet, colors) {
    val start = snippet.matchStart.coerceIn(0, snippet.snippet.length)
    val end = (start + snippet.matchLength).coerceIn(start, snippet.snippet.length)
    if (end <= start) return@remember AnnotatedString(snippet.snippet)
    buildAnnotatedString {
        append(snippet.snippet, 0, start)
        withStyle(SpanStyle(background = colors.highlightBackground, color = colors.highlightText)) {
            append(snippet.snippet, start, end)
        }
        append(snippet.snippet, end, snippet.snippet.length)
    }
}

/** 命中处的高亮底色：与主题强调色同源但压低透明度，深浅色下都能压住正文。 */
internal fun searchSnippetColors(
    accent: Color,
    isDark: Boolean,
    summaryColor: Color,
): SearchSnippetColors = SearchSnippetColors(
    text = summaryColor,
    highlightBackground = accent.copy(alpha = if (isDark) 0.34f else 0.22f),
    highlightText = if (isDark) Color.White else accent,
    label = summaryColor.copy(alpha = 0.78f),
)
