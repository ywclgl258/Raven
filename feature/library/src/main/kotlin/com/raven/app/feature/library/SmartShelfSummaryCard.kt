package com.raven.app.feature.library

import com.raven.app.core.model.SmartShelf

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenStatusPill
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.designsystem.theme.tabular

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RowScope.SmartShelfDescription(
    summary: SmartShelfSummary,
    smart: SmartShelf,
    ruleBadges: List<SmartShelfRuleBadge>,
) {
    val colors = LocalRavenColors.current
    Column(
        modifier = Modifier.weight(1f),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = smart.name,
                style = MaterialTheme.typography.titleMedium,
                color = colors.inkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (smart.isPinned) {
                RavenStatusPill(text = "置顶", tone = RavenStatusTone.ACCENT)
            }
        }

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            ruleBadges.take(4).forEach { badge ->
                RavenStatusPill(
                    text = badge.text,
                    tone = if (badge.accent) RavenStatusTone.ACCENT else RavenStatusTone.NEUTRAL,
                )
            }
        }

        Text(
            text = "实时匹配 ${summary.matchCount} 项作品",
            style = MaterialTheme.typography.labelSmall.tabular(),
            color = colors.inkTertiary,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SmartShelfSummaryCard(
    summary: SmartShelfSummary,
    onClick: () -> Unit,
    onEditClick: () -> Unit,
    onDeleteClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    val smart = summary.smartShelf
    val ruleBadges = remember(smart, summary.siteLabel) {
        buildSmartShelfRuleBadges(smart = smart, siteLabel = summary.siteLabel)
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RavenShapes.CardShape)
            .background(colors.surface1)
            .border(0.5.dp, colors.hairline, RavenShapes.CardShape)
            .ravenSpringPress()
            .clickable(role = Role.Button, onClick = onClick)
            .padding(12.dp)
            .testTag("smart_shelf_card_${smart.id}"),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(RavenShapes.ControlShape)
                .background(colors.crimson.copy(alpha = 0.14f))
                .border(0.5.dp, colors.crimson.copy(alpha = 0.30f), RavenShapes.ControlShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = RavenIcons.Filled.AutoAwesome,
                contentDescription = null,
                tint = colors.crimson,
                modifier = Modifier.size(24.dp),
            )
        }

        SmartShelfDescription(summary, smart, ruleBadges)

        SmartShelfMenu(onEditClick, onDeleteClick, smart)
    }
}
