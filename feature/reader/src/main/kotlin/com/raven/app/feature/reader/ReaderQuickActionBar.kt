package com.raven.app.feature.reader

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.model.ReaderSection

@Composable
internal fun comicMenu(uiState: ReaderUiState, actions: ReaderBottomChromeActions): ReaderMenu {
    val serial = uiState.isSerialComic
    val ready = !uiState.isChapterTransitionLoading
    val tools = listOfNotNull(
        if (serial) ReaderSettingsPage(
            ReaderSection.CATALOG, stringResource(R.string.novel_catalog), "", RavenIcons.AutoMirrored.List,
            actions.onOpenChapters, ready, uiState.activeSheet == ReaderSheet.CHAPTERS,
        ) else null,
        actions.onOpenComments?.let { open ->
            val label = if (actions.chapterComments) R.string.reader_chapter_comments else R.string.reader_comments
            ReaderSettingsPage(
                ReaderSection.COMMENTS, stringResource(label), "", RavenIcons.Outlined.Groups,
                open, active = uiState.activeSheet is ReaderSheet.Comments,
            )
        },
        ReaderSettingsPage(
            ReaderSection.MODE, readerModeLabel(uiState.preferences.mode), "", RavenIcons.Outlined.AutoStories,
            actions.onToggleModePanel, active = uiState.activeQuickPanel == ReaderQuickPanel.MODE,
        ),
        if (uiState.effectiveSpread == 2) ReaderSettingsPage(
            ReaderSection.SPREAD, "双页偏移 +1", "", RavenIcons.Outlined.ViewAgenda,
            actions.onToggleSpreadOffset, active = uiState.preferences.isSpreadShiftedByOne(),
        ) else null,
        ReaderSettingsPage(
            ReaderSection.SETTINGS, "更多设置", "", RavenIcons.Outlined.Tune,
            actions.onOpenSettings, active = uiState.activeSheet is ReaderSheet.Settings,
        ),
        if (serial) ReaderSettingsPage(
            ReaderSection.PREVIOUS, "上一话", "", RavenIcons.Outlined.SkipPrevious, actions.onPreviousChapter,
            enabled = ready && (!uiState.isChapterListReady || uiState.effectivePreviousChapter != null),
        ) else null,
        if (serial) ReaderSettingsPage(
            ReaderSection.NEXT, "下一话", "", RavenIcons.Outlined.SkipNext, actions.onNextChapter,
            enabled = ready && (!uiState.isChapterListReady || uiState.effectiveNextChapter != null),
        ) else null,
    )
    return ReaderMenu(actions.layout, actions.pages, tools)
}
