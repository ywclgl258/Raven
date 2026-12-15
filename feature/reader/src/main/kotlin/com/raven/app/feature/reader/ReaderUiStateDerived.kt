package com.raven.app.feature.reader

import com.raven.app.core.media.reader.ReaderBufferState
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.ReaderMode

/** Derived presentation properties of [ReaderUiState] (split from `ReaderState.kt`). */

val ReaderUiState.displayTitle: String
    get() = if (preferences.mode == ReaderMode.STRIP && !activeStripChapterTitle.isNullOrBlank()) {
        activeStripChapterTitle
    } else {
        detail?.item?.title ?: siteDisplayName
    }

val ReaderUiState.displayCurrentPage: Int
    get() = if (preferences.mode == ReaderMode.STRIP && activeStripChapterPage != null) {
        activeStripChapterPage
    } else {
        currentPage
    }

val ReaderUiState.displayTotalPages: Int
    get() = if (preferences.mode == ReaderMode.STRIP && activeStripChapterTotalPages != null) {
        activeStripChapterTotalPages
    } else {
        totalPages
    }

val ReaderUiState.effectiveSpread: Int
    get() = if (preferences.mode == ReaderMode.SPREAD && isLandscapeViewport) 2 else 1

internal val ReaderUiState.spreadNavigator: ReaderSpreadLayout?
    get() = buildSpreadLayout()

val ReaderUiState.currentSheetPages: List<Int>
    get() = spreadNavigator?.sheetFor(currentPage) ?: listOf(currentPage)

/**
 * Facing-page direction for `SPREAD`. [ReaderMode.SPREAD] itself has no direction, so RTL is
 * resolved from the book language (Japanese originals read right-to-left).
 */
val ReaderUiState.spreadRtl: Boolean
    get() = resolveSpreadRtl(explicitRtl = spreadRtlOverride, language = activeDetail?.item?.language)

/** Facing-page sheet in display order: RTL mirrors the two columns, low page on the right. */
val ReaderUiState.currentSheetDisplayPages: List<Int>
    get() = spreadRenderPages(currentSheetPages, spreadRtl)

val ReaderUiState.activeStripChapter: SerialStripChapter?
    get() = if (preferences.mode == ReaderMode.STRIP && activeStripChapterId != null) {
        appendedChapters.firstOrNull { it.mediaId == activeStripChapterId }
    } else {
        null
    }

val ReaderUiState.activeDetail: GalleryDetail?
    get() = activeStripChapter?.detail ?: detail

internal val ReaderUiState.discussionUrl: String
    get() = activeStripChapter?.url?.takeIf(String::isNotBlank) ?: primaryDiscussionUrl

val ReaderUiState.activeUrl: String
    get() = activeStripChapter?.url?.takeIf(String::isNotBlank)
        ?: detail?.item?.url?.takeIf(String::isNotBlank)
        ?: url

val ReaderUiState.activePageNumbers: List<Int>
    get() = activeStripChapter?.pageNumbers ?: pageNumbers

val ReaderUiState.activeBufferState: ReaderBufferState<LoadedReaderPage>
    get() = activeStripChapter?.bufferState ?: bufferState

val ReaderUiState.effectivePreviousChapter: com.raven.app.core.model.MediaItem?
    get() {
        val idx = activeChapterIndex
        return if (idx >= 0) {
            chapters.getOrNull(idx - 1)?.takeIf { it.url.isNotBlank() }
        } else {
            previousChapter
        }
    }

val ReaderUiState.effectiveNextChapter: com.raven.app.core.model.MediaItem?
    get() {
        val idx = activeChapterIndex
        return if (idx >= 0) {
            chapters.getOrNull(idx + 1)?.takeIf { it.url.isNotBlank() }
        } else {
            nextChapter
        }
    }

val ReaderUiState.tapZoneConfig: TapZoneConfig
    get() = TapZoneConfig.parse(preferences.tapZonePreset, tapZonesEnabled)

/** Custom region→action map decoded from `tap_zone_actions`; `null` keeps the preset behavior. */
val ReaderUiState.tapZoneActions: TapZoneActionsMap?
    get() = preferences.tapZoneActions?.let(TapZoneActionsMap::decode)?.takeUnless { it.isEmpty }

val ReaderUiState.logicalPages: List<LogicalReaderPage>
    get() = buildLogicalPages(
        pageNumbers = pageNumbers,
        pageAspectRatios = pageAspectRatios,
        autoSplitWidePages = autoSplitWidePages &&
            (preferences.mode == ReaderMode.LTR || preferences.mode == ReaderMode.RTL),
    )

val ReaderUiState.displayMediaId: String
    get() = if (preferences.mode == ReaderMode.STRIP) activeStripChapterId ?: mediaId else mediaId

val ReaderUiState.isCurrentPageBookmarked: Boolean
    get() = pageBookmarks.any { it.mediaId == displayMediaId && it.page == displayCurrentPage }

val ReaderUiState.isCurrentPageImageFavorited: Boolean
    get() = displayCurrentPage in imageFavoritePages

val ReaderUiState.isCurrentPageRenderReady: Boolean
    get() {
        val active = activeStripChapter
        if (active != null) {
            if (active.pageNumbers.isEmpty()) return false
            val targetPage = activeStripChapterPage ?: active.pageNumbers.first()
            return targetPage in active.bufferState.pages && targetPage !in active.bufferState.errors
        }
        if (pageNumbers.isEmpty()) return false
        val targetPages = if (preferences.mode == ReaderMode.SPREAD) currentSheetPages else listOf(currentPage)
        return targetPages.all { p -> p in bufferState.pages && p !in bufferState.errors }
    }

val ReaderUiState.progressPercent: Int
    get() = if (displayTotalPages <= 0) 0 else (displayCurrentPage * 100L / displayTotalPages).coerceIn(0L, 100L).toInt()

/** Effective window brightness (`-1f` = follow system, `0f..1f` = explicit override). */
val ReaderUiState.effectiveBrightnessFloat: Float
    get() = if (preferences.brightnessPercent < 0) {
        -1f
    } else {
        (preferences.brightnessPercent.coerceIn(0, 100) / 100f).coerceIn(0.01f, 1f)
    }
