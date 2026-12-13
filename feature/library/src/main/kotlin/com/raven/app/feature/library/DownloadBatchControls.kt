package com.raven.app.feature.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenButtonSize
import com.raven.app.core.designsystem.component.RavenDangerButton
import com.raven.app.core.designsystem.component.RavenFilterChipRow
import com.raven.app.core.designsystem.component.RavenSecondaryButton
import com.raven.app.core.designsystem.component.RavenSecondaryButtonVariant
import com.raven.app.core.designsystem.icon.RavenIcons

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DownloadsBatchControls(
    uiState: DownloadsUiState,
    onPauseAll: () -> Unit,
    onResumeAll: () -> Unit,
    onRetryAll: () -> Unit,
    onCleanCompleted: () -> Unit,
    horizontalPadding: Dp = 16.dp,
) {
    FlowRow(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = horizontalPadding),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (uiState.activeTransferCount > 0) {
            RavenSecondaryButton(
                text = "全部暂停",
                onClick = onPauseAll,
                modifier = Modifier.testTag("downloads_pause_all_button"),
                size = RavenButtonSize.Small,
                variant = RavenSecondaryButtonVariant.Surface1,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                leadingIcon = RavenIcons.Outlined.Pause,
            )
        }
        if (uiState.pausedCount > 0) {
            RavenSecondaryButton(
                text = "全部继续",
                onClick = onResumeAll,
                modifier = Modifier.testTag("downloads_resume_all_button"),
                size = RavenButtonSize.Small,
                variant = RavenSecondaryButtonVariant.Surface1,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                leadingIcon = RavenIcons.Outlined.PlayArrow,
            )
        }
        if (uiState.attentionCount > 0) {
            RavenSecondaryButton(
                text = "重试需处理 (${uiState.attentionCount})",
                onClick = onRetryAll,
                modifier = Modifier.testTag("downloads_retry_all_button"),
                size = RavenButtonSize.Small,
                variant = RavenSecondaryButtonVariant.CrimsonTint,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                leadingIcon = RavenIcons.Outlined.Refresh,
                maxLines = 2,
            )
        }
        if (uiState.completedCount > 0) {
            RavenDangerButton(
                text = if (uiState.isCleaningCompleted) {
                        "清理中…"
                    } else {
                        "清理已完成 (${uiState.completedCount})"
                    },
                onClick = onCleanCompleted,
                modifier = Modifier.testTag("downloads_clean_completed_button"),
                enabled = !uiState.isCleaningCompleted,
                size = RavenButtonSize.Small,
                outlined = true,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                leadingIcon = RavenIcons.Outlined.DeleteSweep,
                maxLines = 2,
            )
        }
    }
}

@Composable
internal fun DownloadsStatusFilterTabs(
    uiState: DownloadsUiState,
    onSelectTab: (DownloadStatusTab) -> Unit,
    modifier: Modifier = Modifier,
    horizontalPadding: Dp = 16.dp,
) {
    RavenFilterChipRow(
        items = DownloadStatusTab.entries,
        selectedItem = uiState.selectedTab,
        labelProvider = { tab -> if (uiState.allCount == 0) tab.label else "${tab.label} ${uiState.countForTab(tab)}" },
        onItemSelected = onSelectTab,
        keyProvider = { it.name },
        contentPadding = PaddingValues(horizontal = horizontalPadding),
        modifier = modifier.testTag("downloads_status_tabs"),
    )
}
