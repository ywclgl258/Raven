package com.raven.app.feature.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.designsystem.theme.tabular
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AudioWorkStatsRow(ui: AudioWorkUiState) {
    val colors = LocalRavenColors.current
    val item = ui.detail?.item
    val parts = buildList {
        item?.id?.takeIf { it.isNotBlank() }?.let { add(it) }
        if (ui.tracks.isNotEmpty()) add("${ui.tracks.size} 轨")
        RavenFormatters.formatDuration(item?.durationSeconds).takeIf { it.isNotEmpty() }?.let { add(it) }
        item?.rating?.takeIf { it > 0f }?.let { rating ->
            add("★ ${String.format(Locale.US, "%.2f", rating)}")
        }
        RavenFormatters.formatCount(item?.views).takeIf { it.isNotEmpty() }?.let { add("$it 收听") }
        item?.dateLabel?.takeIf { it.isNotBlank() }?.let { add(it) }
    }
    if (parts.isEmpty()) return

    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        parts.forEachIndexed { index, part ->
            Text(
                text = part,
                style = MaterialTheme.typography.labelSmall.tabular(),
                color = if (index == 0) colors.inkPrimary else colors.inkTertiary,
                maxLines = 1,
                modifier = Modifier
                    .clip(RavenShapes.SmallShape)
                    .background(if (index == 0) colors.surface2 else colors.surface1)
                    .border(0.5.dp, colors.hairline, RavenShapes.SmallShape)
                    .padding(horizontal = 7.dp, vertical = 3.dp),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AudioCreatorChips(
    ui: AudioWorkUiState,
    onSearchQuery: (String) -> Unit,
) {
    val circle = ui.detail?.item?.author?.name?.takeIf { it.isNotBlank() }
    val voiceActors = ui.detail?.authors.orEmpty()
        .map { it.name.trim() }
        .filter { it.isNotBlank() && it != circle }
        .distinct()
    if (circle == null && voiceActors.isEmpty()) return

    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (circle != null) {
            AudioCreatorPill(
                icon = RavenIcons.Outlined.Groups,
                prefix = "社团",
                name = circle,
                onClick = { onSearchQuery(circle) },
            )
        }
        voiceActors.forEach { cv ->
            AudioCreatorPill(
                icon = RavenIcons.Outlined.Mic,
                prefix = "CV",
                name = cv,
                onClick = { onSearchQuery(cv) },
            )
        }
    }
}

@Composable
private fun AudioCreatorPill(
    icon: ImageVector,
    prefix: String,
    name: String,
    onClick: () -> Unit,
) {
    val feedback = LocalRavenFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val colors = LocalRavenColors.current
    Row(
        modifier = Modifier
            .clip(RavenShapes.PillShape)
            .background(colors.surface2)
            .border(0.5.dp, colors.hairline, RavenShapes.PillShape)
            .ravenSpringPress(interactionSource = interactionSource)
            .clickable(interactionSource = interactionSource,
                indication = LocalIndication.current,
                role = Role.Button,
                onClickLabel = "搜索$prefix $name",
            ) {
                feedback.perform(RavenFeedbackEffect.TAP)
                onClick()
            }
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = colors.crimson,
            modifier = Modifier.size(14.dp),
        )
        Text(
            text = "$prefix · $name",
            style = MaterialTheme.typography.labelSmall,
            color = colors.inkPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
