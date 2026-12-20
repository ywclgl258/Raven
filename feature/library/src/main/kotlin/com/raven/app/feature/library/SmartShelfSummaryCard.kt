package com.raven.app.feature.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenStatusPill
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.tabular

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

    LibraryShelfCard(
        title = smart.name,
        pinned = smart.isPinned,
        icon = RavenIcons.Filled.AutoAwesome,
        onClick = onClick,
        modifier = modifier.testTag("smart_shelf_card_${smart.id}"),
        accentIcon = true,
        menu = { SmartShelfMenu(onEditClick, onDeleteClick, smart) },
    ) {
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
            style = MaterialTheme.typography.bodySmall.tabular(),
            color = colors.inkTertiary,
        )
    }
}
