package com.raven.app.feature.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.raven.app.core.designsystem.icon.RavenIcons

@Composable
internal fun ReaderQuickActionBar(
    uiState: ReaderUiState,
    actions: ReaderBottomChromeActions,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.Top,
    ) {
        if (uiState.isSerialComic) {
            ReaderQuickBarButton(
                icon = RavenIcons.AutoMirrored.List,
                label = stringResource(R.string.novel_catalog),
                active = uiState.activeSheet == ReaderSheet.CHAPTERS,
                enabled = !uiState.isChapterTransitionLoading,
                onClick = actions.onOpenChapters,
                modifier = Modifier.weight(1f).testTag(ReaderTestTags.READER_CHAPTER_PICKER),
            )
        }
        if (actions.onOpenComments != null) {
            val label = if (actions.chapterComments) R.string.reader_chapter_comments else R.string.reader_comments
            ReaderQuickBarButton(
                icon = RavenIcons.Outlined.Groups,
                label = stringResource(label),
                active = uiState.activeSheet is ReaderSheet.Comments,
                onClick = actions.onOpenComments,
                modifier = Modifier.weight(1f),
            )
        }
        ReaderQuickBarButton(
            icon = RavenIcons.Outlined.AutoStories,
            label = readerModeLabel(uiState.preferences.mode),
            active = uiState.activeQuickPanel == ReaderQuickPanel.MODE,
            onClick = actions.onToggleModePanel,
            modifier = Modifier.weight(1f),
        )
        if (uiState.effectiveSpread == 2) {
            ReaderQuickBarButton(
                icon = RavenIcons.Outlined.ViewAgenda,
                label = "双页偏移 +1",
                active = uiState.preferences.isSpreadShiftedByOne(),
                onClick = actions.onToggleSpreadOffset,
                modifier = Modifier.weight(1f),
            )
        }
        ReaderQuickBarButton(
            icon = RavenIcons.Outlined.Tune,
            label = "更多设置",
            active = uiState.activeSheet == ReaderSheet.SETTINGS,
            onClick = actions.onOpenSettings,
            modifier = Modifier.weight(1f),
        )
    }
}
