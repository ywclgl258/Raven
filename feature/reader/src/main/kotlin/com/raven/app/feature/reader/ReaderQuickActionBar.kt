package com.raven.app.feature.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenMorphIcon
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.motion.MorphSpringPreset
import com.raven.app.core.designsystem.motion.RavenMorphIcons

@Composable
internal fun ReaderQuickActionBar(
    uiState: ReaderUiState,
    onOpenThumbnails: () -> Unit,
    onOpenBookmarks: () -> Unit,
    onToggleSpreadOffset: () -> Unit,
    onToggleModePanel: () -> Unit,
    onToggleBrightnessPanel: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ReaderQuickBarButton(
            icon = RavenIcons.Outlined.GridView,
            label = "缩略图",
            active = uiState.activeSheet == ReaderSheet.THUMBNAILS,
            onClick = onOpenThumbnails,
            modifier = Modifier.weight(1f),
        )
        val bookmarkLabel = if (uiState.pageBookmarks.isNotEmpty()) "书签(${uiState.pageBookmarks.size})" else "书签"
        ReaderQuickBarButton(
            label = bookmarkLabel,
            active = uiState.activeSheet == ReaderSheet.BOOKMARKS || uiState.isCurrentPageBookmarked,
            onClick = onOpenBookmarks,
            modifier = Modifier.weight(1f),
        ) { tint ->
            RavenMorphIcon(
                glyph = if (uiState.pageBookmarks.isNotEmpty()) {
                    RavenMorphIcons.BookmarkFilled
                } else {
                    RavenMorphIcons.BookmarkOutline
                },
                contentDescription = bookmarkLabel,
                tint = tint,
                size = 20.dp,
                springPreset = MorphSpringPreset.SNAPPY,
            )
        }
        ReaderQuickBarButton(
            icon = RavenIcons.Outlined.AutoStories,
            label = readerModeLabel(uiState.preferences.mode),
            active = uiState.activeQuickPanel == ReaderQuickPanel.MODE,
            onClick = onToggleModePanel,
            modifier = Modifier.weight(1f),
        )
        if (uiState.effectiveSpread == 2) {
            ReaderQuickBarButton(
                icon = RavenIcons.Outlined.ViewAgenda,
                label = "双页偏移 +1",
                active = uiState.preferences.isSpreadShiftedByOne(),
                onClick = onToggleSpreadOffset,
                modifier = Modifier.weight(1f),
            )
        }
        ReaderAutoPageButton(uiState, onToggleBrightnessPanel, Modifier.weight(1f))
        ReaderQuickBarButton(
            icon = RavenIcons.Outlined.Tune,
            label = "更多设置",
            active = uiState.activeSheet == ReaderSheet.SETTINGS,
            onClick = onOpenSettings,
            modifier = Modifier.weight(1f),
        )
    }
}
