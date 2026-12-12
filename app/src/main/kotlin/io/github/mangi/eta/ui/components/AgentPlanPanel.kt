package io.github.mangi.eta.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.tool.AgentPlanStep
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal data class ChatPlan(val title: String = "", val steps: List<AgentPlanStep> = emptyList()) {
    val done = steps.count { it.status == "completed" }
    val remaining = steps.size - done
}

@Composable
internal fun AgentPlanPanel(plan: ChatPlan) {
    val colors = MiuixTheme.colorScheme
    if (plan.steps.isEmpty()) {
        Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally) {
            Text("☷", fontSize = 34.sp, color = colors.primary)
            Spacer(Modifier.height(12.dp))
            Text(stringResource(R.string.plan_empty), fontWeight = FontWeight.SemiBold, color = colors.onSurface)
            Text(stringResource(R.string.plan_hint), color = colors.onSurfaceVariantSummary,
                fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
        }
        return
    }
    val complete = plan.remaining == 0
    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        Row(Modifier.padding(horizontal = 6.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(plan.title.ifBlank { stringResource(R.string.plan_current) }, fontSize = 15.sp,
                color = colors.onSurface, fontWeight = FontWeight.SemiBold, maxLines = 2,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text("${plan.done} / ${plan.steps.size}", fontSize = 14.sp, fontWeight = FontWeight.Bold,
                color = if (complete) StatusSuccess else colors.primary, modifier = Modifier.padding(start = 12.dp))
        }
        Box(Modifier.padding(horizontal = 6.dp).fillMaxWidth().height(5.dp).clip(CircleShape)
            .background(colors.onSurface.copy(alpha = .09f))) {
            Box(Modifier.fillMaxHeight().fillMaxWidth(plan.done.toFloat() / plan.steps.size)
                .background(if (complete) StatusSuccess else colors.primary, CircleShape))
        }
        LazyColumn(contentPadding = PaddingValues(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            itemsIndexed(plan.steps) { index, step ->
                val done = step.status == "completed"
                val current = step.status == "in_progress"
                val accent = when {
                    done -> StatusSuccess
                    current -> colors.primary
                    else -> colors.onSurfaceVariantSummary
                }
                Row(Modifier.fillMaxWidth().then(if (current) Modifier.background(
                    accent.copy(alpha = .10f), RoundedCornerShape(14.dp)) else Modifier).padding(10.dp),
                    verticalAlignment = Alignment.Top) {
                    Box(Modifier.size(24.dp).then(if (current) Modifier.background(accent, CircleShape)
                        else Modifier.border(1.dp, accent.copy(alpha = if (done) .8f else .36f), CircleShape)),
                        contentAlignment = Alignment.Center) {
                        Text(if (done) "✓" else (index + 1).toString(), fontSize = 12.sp,
                            color = if (current) colors.onPrimary else accent, fontWeight = FontWeight.Bold)
                    }
                    Column(Modifier.padding(start = 12.dp).weight(1f)) {
                        Text(step.step, color = if (done) colors.onSurfaceVariantSummary else colors.onSurface,
                            fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal,
                            fontSize = 15.sp, lineHeight = 22.sp)
                        Text(stringResource(when {
                            current -> R.string.plan_active
                            done -> R.string.plan_done
                            else -> R.string.plan_next
                        }), color = accent, fontSize = 12.sp, modifier = Modifier.padding(top = 3.dp))
                    }
                }
            }
        }
    }
}
