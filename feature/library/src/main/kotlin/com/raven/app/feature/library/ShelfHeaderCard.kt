package com.raven.app.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenPrimaryButton
import com.raven.app.core.designsystem.component.RavenPrimaryButtonVariant
import com.raven.app.core.designsystem.component.RavenSecondaryButton
import com.raven.app.core.designsystem.component.RavenStatusPill
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun ShelfHeaderButtons(
    uiState: ShelfDetailUiState,
    onStartOnlineQueue: () -> Unit,
    onStartOfflineQueue: () -> Unit,
    onOpenOfflinePrep: () -> Unit,
) {
    val colors = LocalRavenColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        RavenPrimaryButton(
            text = "顺序连看",
            onClick = onStartOnlineQueue,
            modifier = Modifier
                .weight(1f)
                .testTag("shelf_sequential_online_button"),
            enabled = uiState.visibleEntries.isNotEmpty(),
            variant = RavenPrimaryButtonVariant.Cta,
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
            leadingIcon = RavenIcons.Filled.PlayArrow,
            maxLines = 2,
        )

        RavenSecondaryButton(
            text = "仅离线连看",
            onClick = onStartOfflineQueue,
            modifier = Modifier
                .weight(1f)
                .testTag("shelf_sequential_offline_button"),
            enabled = uiState.offlinePrep.readyItems.isNotEmpty(),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
            leadingIcon = RavenIcons.Outlined.OfflinePin,
            maxLines = 2,
        )

        RavenIconButton(
            onClick = onOpenOfflinePrep,
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .background(colors.surface2)
                .border(0.5.dp, colors.hairline, CircleShape),
            contentDescription = "离线准备",
        ) {
            Icon(
                imageVector = RavenIcons.Outlined.CloudDownload,
                contentDescription = null,
                tint = colors.inkPrimary,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun ShelfHeaderActionsCard(
    uiState: ShelfDetailUiState,
    onStartOnlineQueue: () -> Unit,
    onStartOfflineQueue: () -> Unit,
    onOpenOfflinePrep: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    val siteLabelMap = remember(uiState.allSiteOptions) {
        uiState.allSiteOptions.associate { it.siteId to it.label }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RavenShapes.CardShape)
            .background(colors.surface1)
            .border(0.5.dp, colors.hairline, RavenShapes.CardShape)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (uiState.note.isNotBlank()) {
            Text(
                text = uiState.note,
                style = MaterialTheme.typography.bodySmall,
                color = colors.inkSecondary,
            )
        }

        uiState.smartShelf?.let { smart ->
            val badges = remember(smart, siteLabelMap) {
                buildSmartShelfRuleBadges(smart = smart, siteLabels = siteLabelMap)
            }
            androidx.compose.foundation.layout.FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.testTag("shelf_smart_rule_badges"),
            ) {
                badges.forEach { badge ->
                    RavenStatusPill(
                        text = badge.text,
                        tone = if (badge.accent) RavenStatusTone.ACCENT else RavenStatusTone.NEUTRAL,
                    )
                }
            }
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RavenStatusPill(
                text = "已离线 ${uiState.offlinePrep.readyItems.size}",
                tone = RavenStatusTone.SUCCESS,
                icon = RavenIcons.Filled.CloudDone,
            )
            if (uiState.offlinePrep.queuedItems.isNotEmpty()) {
                RavenStatusPill(
                    text = "队列中 ${uiState.offlinePrep.queuedItems.size}",
                    tone = RavenStatusTone.WARNING,
                )
            }
            if (uiState.offlinePrep.missingItems.isNotEmpty()) {
                RavenStatusPill(
                    text = "待下载 ${uiState.offlinePrep.missingItems.size}",
                    tone = RavenStatusTone.NEUTRAL,
                )
            }
        }

        ShelfHeaderButtons(uiState, onStartOnlineQueue, onStartOfflineQueue, onOpenOfflinePrep)
    }
}
