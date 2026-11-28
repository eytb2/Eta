package io.github.mangi.eta.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.mangi.eta.R
import io.github.mangi.eta.ui.model.FindInConversationState
import kotlinx.coroutines.flow.distinctUntilChanged
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 会话内「查找」浮条：浏览器 Ctrl+F 式的逐条上下跳转。
 *
 * 输入即时回传（防抖在状态层），命中计数与跳转按钮随结果刷新；
 * 更早的分页尚未加载时用一行说明告知，避免把「本页无结果」误解为「全会话无结果」。
 */
@Composable
internal fun ChatFindBar(
    state: FindInConversationState,
    hasEarlierMessages: Boolean,
    onQueryChange: (String) -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MiuixTheme.colorScheme
    val textStyles = MiuixTheme.textStyles
    val accent = colors.primary
    val focusRequester = remember { FocusRequester() }
    val currentOnQueryChange by rememberUpdatedState(onQueryChange)
    val currentOnNext by rememberUpdatedState(onNext)

    // 打开即聚焦，输入框直接可用；IME 的下一个动作等价于「下一条」。
    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
    }
    BackHandler { onClose() }

    // 外部清空（切换会话等）时同步输入框，避免残留上一次的关键字。
    val textFieldState = rememberTextFieldState(initialText = state.query)
    val lastSynced = remember { arrayOf(state.query) }
    LaunchedEffect(state.query) {
        lastSynced[0] = state.query
        if (textFieldState.text.toString() != state.query) {
            textFieldState.setTextAndPlaceCursorAtEnd(state.query)
        }
    }
    LaunchedEffect(textFieldState) {
        snapshotFlow { textFieldState.text.toString() }
            .distinctUntilChanged()
            .collect { text ->
                if (text != lastSynced[0]) {
                    lastSynced[0] = text
                    currentOnQueryChange(text)
                }
            }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(colors.surfaceContainerHigh)
            .border(0.5.dp, colors.outline.copy(alpha = 0.35f), RoundedCornerShape(16.dp))
            .padding(horizontal = 6.dp, vertical = 6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(modifier = Modifier.weight(1f)) {
                if (textFieldState.text.isEmpty()) {
                    Text(
                        text = stringResource(R.string.chat_find_hint),
                        style = textStyles.body2.copy(fontSize = 14.sp),
                        color = colors.onSurfaceVariantSummary.copy(alpha = 0.6f),
                        maxLines = 1,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 10.dp),
                    )
                }
                BasicTextField(
                    state = textFieldState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focusRequester),
                    textStyle = textStyles.body2.copy(fontSize = 14.sp, color = colors.onSurface),
                    cursorBrush = SolidColor(accent),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                    onKeyboardAction = { currentOnNext() },
                    lineLimits = TextFieldLineLimits.SingleLine,
                )
            }

            // 命中计数：x/y；无结果时给出明确文案，不显示 0/0。
            val counterText = when {
                state.query.isBlank() -> null
                state.isSearching -> null
                state.totalMatches == 0 -> stringResource(R.string.chat_find_no_results)
                else -> stringResource(
                    R.string.chat_find_count,
                    state.activeIndex + 1,
                    state.totalMatches,
                )
            }
            if (counterText != null) {
                Text(
                    text = counterText,
                    style = textStyles.footnote1.copy(
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        textAlign = TextAlign.End,
                    ),
                    color = if (state.totalMatches == 0) {
                        colors.onSurfaceVariantSummary.copy(alpha = 0.6f)
                    } else {
                        accent
                    },
                    maxLines = 1,
                    modifier = Modifier.padding(horizontal = 6.dp),
                )
            }

            val navEnabled = state.totalMatches > 1
            IconButton(
                onClick = onPrevious,
                enabled = navEnabled,
                minWidth = 34.dp,
                minHeight = 34.dp,
            ) {
                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowUp,
                    contentDescription = stringResource(R.string.chat_find_previous),
                    modifier = Modifier.size(18.dp),
                    tint = if (navEnabled) {
                        colors.onSurface.copy(alpha = 0.8f)
                    } else {
                        colors.onSurfaceVariantSummary.copy(alpha = 0.35f)
                    },
                )
            }
            IconButton(
                onClick = onNext,
                enabled = state.totalMatches > 0,
                minWidth = 34.dp,
                minHeight = 34.dp,
            ) {
                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowDown,
                    contentDescription = stringResource(R.string.chat_find_next),
                    modifier = Modifier.size(18.dp),
                    tint = if (state.totalMatches > 0) {
                        colors.onSurface.copy(alpha = 0.8f)
                    } else {
                        colors.onSurfaceVariantSummary.copy(alpha = 0.35f)
                    },
                )
            }
            IconButton(onClick = onClose, minWidth = 34.dp, minHeight = 34.dp) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = stringResource(R.string.chat_find_close),
                    modifier = Modifier.size(16.dp),
                    tint = colors.onSurfaceVariantSummary,
                )
            }
        }

        // 当前页无命中但仍有未加载的更早消息时，提示可继续向上查找。
        if (state.query.isNotBlank() && !state.isSearching &&
            state.totalMatches == 0 && hasEarlierMessages
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 10.dp, end = 4.dp, bottom = 2.dp),
                horizontalArrangement = Arrangement.Start,
            ) {
                Text(
                    text = stringResource(R.string.chat_find_earlier_unloaded),
                    style = textStyles.footnote1.copy(fontSize = 11.sp),
                    color = colors.onSurfaceVariantSummary.copy(alpha = 0.72f),
                )
            }
        }
    }
}

/** 查找浮条的容器：贴顶悬浮，不遮挡输入器，随键盘抬升。 */
@Composable
internal fun ChatFindBarOverlay(
    visible: Boolean,
    state: FindInConversationState,
    hasEarlierMessages: Boolean,
    onQueryChange: (String) -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!visible) return
    Box(
        modifier = modifier
            .fillMaxWidth()
            .imePadding(),
    ) {
        ChatFindBar(
            state = state,
            hasEarlierMessages = hasEarlierMessages,
            onQueryChange = onQueryChange,
            onNext = onNext,
            onPrevious = onPrevious,
            onClose = onClose,
            modifier = Modifier.align(Alignment.TopCenter),
        )
    }
}
