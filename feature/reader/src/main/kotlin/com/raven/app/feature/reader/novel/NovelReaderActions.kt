package com.raven.app.feature.reader.novel

import androidx.compose.runtime.Stable
import com.raven.app.core.database.model.NovelTypographySettings
import com.raven.app.core.model.NovelChapterRef

/**
 * Immutable event sink for the novel reader screen. Built once in [NovelReaderScreen] from the
 * ViewModel and threaded through child composables so they never see the ViewModel itself.
 */
@Stable
internal class NovelReaderActions(
    val reloadCurrent: () -> Unit,
    val openChapter: (NovelChapterRef) -> Unit,
    val openPreviousChapter: () -> Unit,
    val openNextChapter: () -> Unit,
    val toggleAutoScroll: () -> Unit,
    val onTouchPausesAutoScroll: () -> Unit,
    val toggleChrome: () -> Unit,
    val setTocSheetVisible: (Boolean) -> Unit,
    val setSettingsSheetVisible: (Boolean) -> Unit,
    val selectSettingsTab: (Int) -> Unit,
    val toggleTocOrder: () -> Unit,
    val updateTypography: ((NovelTypographySettings) -> NovelTypographySettings) -> Unit,
    val reportReadingPosition: (blockIndex: Int, percent: Int) -> Unit,
    val flushProgress: () -> Unit,
    val ensureVolumeLoaded: (Int) -> Unit,
    val openSearch: () -> Unit,
    val closeSearch: () -> Unit,
    val setSearchQuery: (String) -> Unit,
    val jumpToHit: (NovelSearchHit) -> Unit,
    val buildTxtExport: suspend () -> String?,
)

/** Builds the immutable novel reader event sink from the screen's ViewModel. */
internal fun novelReaderActions(viewModel: NovelReaderViewModel): NovelReaderActions = NovelReaderActions(
    reloadCurrent = viewModel::reloadCurrent,
    openChapter = viewModel::openChapter,
    openPreviousChapter = { viewModel.openPreviousChapter() },
    openNextChapter = { viewModel.openNextChapter() },
    toggleAutoScroll = viewModel::toggleAutoScroll,
    onTouchPausesAutoScroll = viewModel::onTouchPausesAutoScroll,
    toggleChrome = viewModel::toggleChrome,
    setTocSheetVisible = viewModel::setTocSheetVisible,
    setSettingsSheetVisible = viewModel::setSettingsSheetVisible,
    selectSettingsTab = viewModel::selectSettingsTab,
    toggleTocOrder = viewModel::toggleTocOrder,
    updateTypography = viewModel::updateTypography,
    reportReadingPosition = viewModel::reportReadingPosition,
    flushProgress = viewModel::flushProgress,
    ensureVolumeLoaded = viewModel::ensureVolumeLoaded,
    openSearch = viewModel::openSearch,
    closeSearch = viewModel::closeSearch,
    setSearchQuery = viewModel::setSearchQuery,
    jumpToHit = viewModel::jumpToHit,
    buildTxtExport = viewModel::buildTxtExport,
)
