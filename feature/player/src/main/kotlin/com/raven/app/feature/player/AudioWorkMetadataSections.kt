package com.raven.app.feature.player

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.ui.text.style.TextAlign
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
internal fun AudioWorkStatsRow(ui: AudioWorkUiState, centered: Boolean = false) {
    val colors = LocalRavenColors.current
    val item = ui.detail?.item
    val workCode = item?.id?.takeIf { it.isNotBlank() }
    val statParts = buildList {
        if (ui.tracks.isNotEmpty()) add("${ui.tracks.size} 轨")
        RavenFormatters.formatDuration(item?.durationSeconds).takeIf { it.isNotEmpty() }?.let { add(it) }
        item?.rating?.takeIf { it > 0f }?.let { rating ->
            add("★ ${String.format(Locale.US, "%.2f", rating)}")
        }
        RavenFormatters.formatCount(item?.views).takeIf { it.isNotEmpty() }?.let { add("$it 收听") }
        item?.dateLabel?.takeIf { it.isNotBlank() }?.let { add(it) }
    }
    if (workCode == null && statParts.isEmpty()) return

    val horizontalAlignment = if (centered) Alignment.CenterHorizontally else Alignment.Start
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp, horizontalAlignment),
        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
    ) {
        if (workCode != null) {
            Text(
                text = workCode,
                style = MaterialTheme.typography.labelSmall.tabular(),
                color = colors.inkPrimary,
                maxLines = 1,
                modifier = Modifier
                    .clip(RavenShapes.BadgeShape)
                    .background(colors.surface2)
                    .border(0.5.dp, colors.hairline, RavenShapes.BadgeShape)
                    .padding(horizontal = 7.dp, vertical = 2.dp),
            )
        }
        if (statParts.isNotEmpty()) {
            Text(
                text = statParts.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall.tabular(),
                color = colors.inkSecondary,
                textAlign = if (centered) TextAlign.Center else TextAlign.Start,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AudioCreatorChips(
    ui: AudioWorkUiState,
    onSearchQuery: (String) -> Unit,
    centered: Boolean = false,
) {
    val circle = ui.detail?.item?.author?.name?.takeIf { it.isNotBlank() }
    val voiceActors = ui.detail?.authors.orEmpty()
        .map { it.name.trim() }
        .filter { it.isNotBlank() && it != circle }
        .distinct()
    if (circle == null && voiceActors.isEmpty()) return

    val horizontalAlignment = if (centered) Alignment.CenterHorizontally else Alignment.Start
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp, horizontalAlignment),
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
            .heightIn(min = 32.dp)
            .clip(RavenShapes.PillShape)
            .background(colors.surface1)
            .border(0.5.dp, colors.hairline, RavenShapes.PillShape)
            .ravenSpringPress(interactionSource = interactionSource)
            .clickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                role = Role.Button,
                onClickLabel = "搜索$prefix $name",
            ) {
                feedback.perform(RavenFeedbackEffect.TAP)
                onClick()
            }
            .padding(horizontal = 11.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = colors.inkSecondary,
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
