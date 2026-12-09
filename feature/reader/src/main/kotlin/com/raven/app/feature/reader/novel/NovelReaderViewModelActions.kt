package com.raven.app.feature.reader.novel

import com.raven.app.core.database.model.NovelTypographySettings
import com.raven.app.core.model.NovelChapterRef
import kotlinx.coroutines.flow.update

/**
 * NovelReaderViewModel actions as same-package extensions; call sites are unchanged.
 */

internal fun NovelReaderViewModel.reloadCurrent() {
        val current = _uiState.value.content
        loadChapter(current?.url ?: route.chapterUrl, chapterIdHint = current?.chapterId ?: route.chapterId, forceNetwork = true)
    }

internal fun NovelReaderViewModel.openChapter(chapter: NovelChapterRef) {
        _uiState.update { it.copy(showTocSheet = false) }
        loadChapter(chapter.url, chapterIdHint = chapter.id)
    }

internal fun NovelReaderViewModel.openPreviousChapter(): Boolean = openAdjacentChapter(step = -1)

internal fun NovelReaderViewModel.openNextChapter(): Boolean = openAdjacentChapter(step = 1)

internal fun NovelReaderViewModel.toggleAutoScroll() = _uiState.update { it.copy(autoScrollEnabled = !it.autoScrollEnabled) }

internal fun NovelReaderViewModel.onTouchPausesAutoScroll() {
        if (_uiState.value.autoScrollEnabled) _uiState.update { it.copy(autoScrollEnabled = false) }
    }

internal fun NovelReaderViewModel.toggleChrome() = _uiState.update { it.copy(showChrome = !it.showChrome) }

internal fun NovelReaderViewModel.setTocSheetVisible(visible: Boolean) = _uiState.update { it.copy(showTocSheet = visible) }

internal fun NovelReaderViewModel.setSettingsSheetVisible(visible: Boolean) = _uiState.update { it.copy(showSettingsSheet = visible) }

internal fun NovelReaderViewModel.selectSettingsTab(tab: Int) = _uiState.update { it.copy(activeSettingsTab = tab.coerceIn(0, 3)) }

internal fun NovelReaderViewModel.toggleTocOrder() = _uiState.update { it.copy(isTocReversed = !it.isTocReversed) }

internal fun NovelReaderViewModel.updateTypography(transform: (NovelTypographySettings) -> NovelTypographySettings) =
        typographyDelegate.update(transform)

internal fun NovelReaderViewModel.updateFontFamily(family: NovelFontFamily) = displayDelegate.updateFontFamily(family)

internal fun NovelReaderViewModel.updatePageAnimation(animation: NovelPageAnimation) = displayDelegate.updatePageAnimation(animation)

internal fun NovelReaderViewModel.reportReadingPosition(blockIndex: Int, percent: Int) =
        progressDelegate.report(blockIndex, percent)

internal fun NovelReaderViewModel.flushProgress() = progressDelegate.flush()

internal fun NovelReaderViewModel.ensureVolumeLoaded(volumeIndex: Int) = volumeDelegate.ensureLoaded(volumeIndex)

internal fun NovelReaderViewModel.openChapterAt(chapterUrl: String, chapterId: String, blockIndex: Int) {
        _uiState.update { it.copy(showTocSheet = false, initialBlockIndex = blockIndex) }
        loadChapter(chapterUrl, chapterIdHint = chapterId)
    }

internal fun NovelReaderViewModel.openSearch() = searchDelegate.open()

internal fun NovelReaderViewModel.closeSearch() = searchDelegate.close()

internal fun NovelReaderViewModel.setSearchQuery(query: String) = searchDelegate.setQuery(query)

internal fun NovelReaderViewModel.jumpToHit(hit: NovelSearchHit) = searchDelegate.jumpTo(hit)

internal suspend fun NovelReaderViewModel.buildTxtExport(): String? =
        searchDelegate.buildTxtExport(_uiState.value.novelTitle.ifBlank { route.novelTitle })
