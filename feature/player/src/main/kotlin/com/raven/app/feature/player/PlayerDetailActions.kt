package com.raven.app.feature.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.raven.app.core.designsystem.component.RavenDetailActionBar
import com.raven.app.core.designsystem.component.RavenDetailActionItem
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.model.DownloadStatus

@Composable
internal fun PlayerActionStrip(
    uiState: PlayerUiState,
    onToggleWatchLater: () -> Unit,
    onToggleFavorite: () -> Unit,
    onOpenDownloadSheet: () -> Unit,
    onOpenAddBookmark: () -> Unit,
    onShareClick: () -> Unit,
    onOpenExternalPlayers: () -> Unit,
    modifier: Modifier = Modifier,
    onToggleLike: () -> Unit = {},
    onOpenCast: () -> Unit = {},
    onOpenShelfPicker: () -> Unit = {},
    onCrossSiteWorkSearch: (() -> Unit)? = null,
) {
    val downloadLabel = when {
        uiState.isLocal -> "本地"
        uiState.isOfflineDownloaded -> "已下载"
        uiState.downloadStatus == DownloadStatus.DOWNLOADING ->
            "${(uiState.downloadProgress * 100f).toInt()}%"
        uiState.downloadStatus == DownloadStatus.QUEUED -> "队列中"
        else -> "下载"
    }
    var showMoreSheet by rememberSaveable { mutableStateOf(false) }

    val primaryActions = buildList {
        addAll(buildPlayerPersonalActionItems(uiState, onToggleWatchLater, onToggleFavorite))
        addAll(buildPlayerMediaActionItems(uiState, downloadLabel, onOpenDownloadSheet, onOpenAddBookmark))
        add(
            RavenDetailActionItem(
                id = "more",
                label = "更多",
                icon = RavenIcons.Outlined.MoreVert,
                testTag = "player_action_more",
                onClick = { showMoreSheet = true },
            ),
        )
    }

    RavenDetailActionBar(
        actions = primaryActions,
        frosted = false,
        modifier = modifier,
    )

    if (showMoreSheet) {
        PlayerMoreActionsSheet(
            uiState = uiState,
            onToggleLike = onToggleLike,
            onOpenShelfPicker = onOpenShelfPicker,
            onCrossSiteWorkSearch = onCrossSiteWorkSearch,
            onOpenCast = onOpenCast,
            onShareClick = onShareClick,
            onOpenExternalPlayers = onOpenExternalPlayers,
            onDismiss = { showMoreSheet = false },
        )
    }
}
