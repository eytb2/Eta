package io.github.mangi.eta.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.tool.AgentPlanPayload
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun AgentPlanCard(payload: AgentPlanPayload, modifier: Modifier = Modifier) {
    Column(modifier.padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(R.string.tool_update_plan), style = MiuixTheme.textStyles.body2)
        if (payload.explanation.isNotBlank()) {
            Text(payload.explanation, style = MiuixTheme.textStyles.footnote1)
        }
        payload.plan.forEach { step ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(when (step.status) { "completed" -> "✓"; "in_progress" -> "●"; else -> "○" },
                    color = if (step.status == "in_progress") MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurfaceVariantSummary)
                Column {
                    Text(step.step, style = MiuixTheme.textStyles.body2)
                    Text(stringResource(when (step.status) {
                        "completed" -> R.string.plan_completed
                        "in_progress" -> R.string.plan_in_progress
                        else -> R.string.plan_pending
                    }), style = MiuixTheme.textStyles.footnote2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                }
            }
        }
    }
}
