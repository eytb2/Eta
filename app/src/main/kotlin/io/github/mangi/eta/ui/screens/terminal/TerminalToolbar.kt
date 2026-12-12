package io.github.mangi.eta.ui.screens.terminal
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.window.Popup
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.Column
import top.yukonga.miuix.kmp.icon.symbol.More
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.heightIn

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.terminal.TerminalEnvironment
import io.github.mangi.eta.agent.terminal.isLinux
import io.github.mangi.eta.ui.components.TopBarBackButton
import io.github.mangi.eta.ui.components.StatusSuccess
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Computer
import top.yukonga.miuix.kmp.icon.symbol.DigitalStatistics
import top.yukonga.miuix.kmp.icon.symbol.Layers
import top.yukonga.miuix.kmp.icon.symbol.ListView
import top.yukonga.miuix.kmp.squircle.squircleBackground
import top.yukonga.miuix.kmp.symbol.VariableSymbol
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 终端两种视图互相切换的目标；工具栏只显示目标模式的图标，避免文字按钮挤占空间。 */
internal enum class TerminalModeTarget { CONSOLE, BLOCKS }

/**
 * 块式终端与控制台共用的统一工具栏：左侧返回按钮与环境分段切换，右侧菜单提供会话、守护任务与视图切换。
 */
@Composable
internal fun TerminalToolbar(
    environment: TerminalEnvironment,
    linuxEnvironment: TerminalEnvironment,
    onSwitchEnvironment: (TerminalEnvironment) -> Unit,
    sessionCount: Int,
    daemonRunning: Boolean,
    onOpenSessions: () -> Unit,
    onOpenTasks: () -> Unit,
    modeTarget: TerminalModeTarget?,
    onSwitchMode: () -> Unit,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
) {
    var showActions by remember { mutableStateOf(false) }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .heightIn(min = 48.dp)
            .padding(horizontal = 4.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) {
            TopBarBackButton(onClick = onBack, modifier = Modifier.size(44.dp))
        }
        EnvironmentSegments(
            options = listOf(TerminalEnvironment.ANDROID, linuxEnvironment),
            selected = environment,
            onSelect = onSwitchEnvironment,
            modifier = Modifier.weight(1f),
        )
        Box {
            ToolbarIcon(
                icon = MiuixIcons.Symbol.More,
                contentDescription = stringResource(R.string.terminal_manage_title),
                badge = sessionCount.takeIf { it > 1 }?.toString(),
                dot = daemonRunning,
                onClick = { showActions = true },
            )
            if (showActions) {
                Popup(
                    alignment = Alignment.TopEnd,
                    onDismissRequest = { showActions = false },
                    properties = PopupProperties(focusable = true),
                ) {
                    Column(Modifier.widthIn(min = 180.dp, max = 280.dp)
                        .squircleBackground(MiuixTheme.colorScheme.surfaceContainer, 12.dp).padding(6.dp)) {
                        TerminalMenuAction(stringResource(R.string.terminal_sessions), MiuixIcons.Symbol.Layers) {
                            showActions = false; onOpenSessions()
                        }
                        TerminalMenuAction(stringResource(R.string.terminal_daemon_tasks), MiuixIcons.Symbol.DigitalStatistics) {
                            showActions = false; onOpenTasks()
                        }
                        if (modeTarget != null) TerminalMenuAction(
                            stringResource(if (modeTarget == TerminalModeTarget.CONSOLE) R.string.terminal_console_mode else R.string.terminal_block_mode),
                            if (modeTarget == TerminalModeTarget.CONSOLE) MiuixIcons.Symbol.Computer else MiuixIcons.Symbol.ListView,
                        ) { showActions = false; onSwitchMode() }
                    }
                }
            }
        }
    }
}

@Composable
private fun TerminalMenuAction(label: String, icon: VariableSymbol, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClick = onClick).padding(10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(painter = rememberSymbolPainter(icon), contentDescription = null, modifier = Modifier.size(20.dp), tint = MiuixTheme.colorScheme.onSurface)
        Text(label, color = MiuixTheme.colorScheme.onSurface)
    }
}

@Composable
private fun EnvironmentSegments(
    options: List<TerminalEnvironment>,
    selected: TerminalEnvironment,
    onSelect: (TerminalEnvironment) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MiuixTheme.colorScheme
    Row(
        modifier = modifier
            .squircleBackground(colors.surfaceContainer, 12.dp)
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        options.forEach { option ->
            val isSelected = option == selected || (option.isLinux && selected.isLinux)
            val background by animateColorAsState(
                targetValue = if (isSelected) colors.surface else Color.Transparent,
                label = "segmentBackground",
            )
            val label = when (option) {
                TerminalEnvironment.ANDROID -> stringResource(R.string.terminal_tab_android)
                else -> stringResource(R.string.terminal_tab_linux)
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 40.dp)
                    .squircleBackground(background, 9.dp)
                    .semantics {
                        role = Role.Tab
                        this.selected = isSelected
                    }
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = { onSelect(option) },
                    )
                    .padding(horizontal = 6.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    style = MiuixTheme.textStyles.footnote1,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (isSelected) colors.onSurface else colors.onSurfaceVariantSummary,
                )
            }
        }
    }
}

@Composable
private fun ToolbarIcon(
    icon: VariableSymbol,
    contentDescription: String,
    onClick: () -> Unit,
    badge: String? = null,
    dot: Boolean = false,
) {
    IconButton(onClick = onClick, minWidth = 40.dp, minHeight = 40.dp) {
        Box {
            Icon(
                painter = rememberSymbolPainter(icon),
                contentDescription = contentDescription,
                modifier = Modifier.size(20.dp),
                tint = MiuixTheme.colorScheme.onSurfaceVariantActions,
            )
            when {
                badge != null -> Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = 6.dp, y = (-4).dp)
                        .squircleBackground(MiuixTheme.colorScheme.primary, 6.dp)
                        .padding(horizontal = 4.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = badge,
                        style = MiuixTheme.textStyles.footnote2,
                        fontWeight = FontWeight.SemiBold,
                        color = MiuixTheme.colorScheme.onPrimary,
                    )
                }
                dot -> Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = 2.dp, y = (-1).dp)
                        .size(6.dp)
                        .background(StatusSuccess, CircleShape),
                )
            }
        }
    }
}

/** 行内状态圆点：运行中为成功色，空闲为次要色，已退出为错误色。 */
@Composable
internal fun StatusDot(color: Color, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(7.dp)
            .background(color, CircleShape),
    )
}

/** 列表行尾的紧凑图标操作。 */
@Composable
internal fun RowIconAction(
    icon: VariableSymbol,
    contentDescription: String,
    onClick: () -> Unit,
    tint: Color = MiuixTheme.colorScheme.onSurfaceVariantActions,
) {
    IconButton(onClick = onClick, minWidth = 36.dp, minHeight = 36.dp) {
        Icon(
            painter = rememberSymbolPainter(icon),
            contentDescription = contentDescription,
            modifier = Modifier.size(19.dp),
            tint = tint,
        )
    }
}

