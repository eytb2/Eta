package io.github.mangi.eta.ui.screens.terminal

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.terminal.TerminalEnvironment
import io.github.mangi.eta.ui.state.ConsoleSessionUi
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.squircle.squircleBackground
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** Persistent tabs for every PTY, across Android and Linux; + always creates a new PTY. */
@Composable
internal fun ConsoleSessionTabs(
    sessions: List<ConsoleSessionUi>,
    activeSessionId: String?,
    onSelect: (String) -> Unit,
    onClose: (String) -> Unit,
    onNew: () -> Unit,
) {
    val colors = MiuixTheme.colorScheme
    val listState = rememberLazyListState()
    LaunchedEffect(activeSessionId, sessions.size) {
        val index = sessions.indexOfFirst { it.id == activeSessionId }
        if (index >= 0) listState.animateScrollToItem(index)
    }
    Row(
        modifier = Modifier.fillMaxWidth().height(44.dp).padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LazyRow(
            state = listState,
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items(sessions, key = { it.id }) { session ->
                val active = session.id == activeSessionId
                val environment = stringResource(if (session.environment == TerminalEnvironment.ANDROID) R.string.terminal_tab_android else R.string.terminal_tab_linux)
                val label = "$environment ${session.id.removePrefix("c").removePrefix("s")}"
                Row(
                    modifier = Modifier
                        .height(40.dp)
                        .squircleBackground(if (active) colors.surfaceContainer else colors.surface, 10.dp)
                        .semantics { role = Role.Tab; selected = active }
                        .clickable { onSelect(session.id) }
                        .padding(start = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (session.exited) "$label · ${stringResource(R.string.terminal_session_exited)}" else label,
                        modifier = Modifier.widthIn(max = 160.dp),
                        style = MiuixTheme.textStyles.footnote1,
                        color = if (active) colors.primary else colors.onSurfaceVariantSummary,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    IconButton(onClick = { onClose(session.id) }, minWidth = 40.dp, minHeight = 40.dp) {
                        Icon(Icons.Rounded.Close, "${stringResource(R.string.terminal_close_session)} $label", Modifier.size(16.dp), tint = colors.onSurfaceVariantActions)
                    }
                }
            }
        }
        IconButton(onClick = onNew, minWidth = 44.dp, minHeight = 44.dp) {
            Icon(Icons.Rounded.Add, stringResource(R.string.terminal_new_session), Modifier.size(22.dp), tint = colors.primary)
        }
    }
}
