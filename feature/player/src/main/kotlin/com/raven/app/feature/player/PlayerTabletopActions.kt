package com.raven.app.feature.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.icon.RavenIcons

@Composable
internal fun TabletopActions(
    uiState: PlayerUiState,
    onOpenSpeedSheet: () -> Unit,
    onOpenQualitySheet: () -> Unit,
    onOpenSettingsSheet: () -> Unit,
    onOpenQueueSheet: () -> Unit,
    onOpenAddBookmark: () -> Unit,
    onExecuteSkipPrompt: () -> Unit,
) {
    LazyRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(vertical = 2.dp),
    ) {
        uiState.activeSkipPrompt?.let { prompt ->
            item(key = "tabletop_skip") {
                TabletopActionChip(
                    icon = RavenIcons.Filled.SkipNext,
                    label = prompt.label,
                    highlighted = true,
                    onClick = onExecuteSkipPrompt,
                )
            }
        }
        item(key = "tabletop_speed") {
            TabletopActionChip(
                icon = RavenIcons.Outlined.Speed,
                label = uiState.activeSpeedLabel,
                highlighted = uiState.effectivePlaybackSpeed != 1.0f || uiState.local.isTemporarySpeedLocked,
                onClick = onOpenSpeedSheet,
            )
        }
        if (uiState.canChooseQuality) {
            item(key = "tabletop_quality") {
                TabletopActionChip(
                    icon = RavenIcons.Outlined.Hd,
                    label = uiState.activeQualityLabel,
                    onClick = onOpenQualitySheet,
                )
            }
        }
        uiState.queue?.let { queue ->
            item(key = "tabletop_queue") {
                TabletopActionChip(
                    icon = RavenIcons.AutoMirrored.QueueMusic,
                    label = "队列 ${queue.currentIndex + 1}/${queue.totalCount}",
                    highlighted = true,
                    onClick = onOpenQueueSheet,
                )
            }
        }
        item(key = "tabletop_bookmark") {
            TabletopActionChip(
                icon = RavenIcons.Outlined.BookmarkAdd,
                label = "添加书签",
                onClick = onOpenAddBookmark,
            )
        }
        item(key = "tabletop_settings") {
            TabletopActionChip(
                icon = RavenIcons.Outlined.Tune,
                label = "更多设置",
                onClick = onOpenSettingsSheet,
            )
        }
    }
}
