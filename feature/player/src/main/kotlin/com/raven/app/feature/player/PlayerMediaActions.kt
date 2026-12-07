package com.raven.app.feature.player

import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenDetailActionItem
import com.raven.app.core.designsystem.component.RavenMorphIcon
import com.raven.app.core.designsystem.motion.MorphSpringPreset
import com.raven.app.core.designsystem.motion.RavenMorphIcons

internal fun buildPlayerMediaActionItems(
    uiState: PlayerUiState,
    downloadLabel: String,
    onOpenDownloadSheet: () -> Unit,
    onOpenAddBookmark: () -> Unit,
): List<RavenDetailActionItem> = listOf(
    RavenDetailActionItem(
        id = "download",
        label = downloadLabel,
        active = uiState.isOfflineDownloaded,
        enabled = !uiState.isLocal,
        testTag = PlayerTestTags.PLAYER_ACTION_DOWNLOAD,
        onClick = onOpenDownloadSheet,
    ) { tint, iconModifier ->
        RavenMorphIcon(
            glyph = if (uiState.isOfflineDownloaded) RavenMorphIcons.DownloadDone else RavenMorphIcons.Download,
            contentDescription = downloadLabel,
            tint = tint,
            size = 20.dp,
            springPreset = MorphSpringPreset.SNAPPY,
            modifier = iconModifier,
        )
    },
    RavenDetailActionItem(
        id = "bookmark",
        label = "书签",
        active = uiState.timeBookmarks.isNotEmpty(),
        testTag = PlayerTestTags.PLAYER_ACTION_BOOKMARK,
        onClick = onOpenAddBookmark,
    ) { tint, iconModifier ->
        RavenMorphIcon(
            glyph = if (uiState.timeBookmarks.isNotEmpty()) RavenMorphIcons.BookmarkFilled else RavenMorphIcons.BookmarkOutline,
            contentDescription = "书签",
            tint = tint,
            size = 20.dp,
            springPreset = MorphSpringPreset.SNAPPY,
            modifier = iconModifier,
        )
    },
)
