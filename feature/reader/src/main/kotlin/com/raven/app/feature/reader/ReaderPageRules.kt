package com.raven.app.feature.reader

import com.raven.app.core.media.reader.ReaderBufferState
import com.raven.app.core.media.reader.SpreadNavigator
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.ReaderMode
import com.raven.app.core.model.ReaderStartPosition
import com.raven.app.core.model.ReadingProgress

/**
 * Page-resolution rules shared by the reader ViewModel: which page to open at, the nearest
 * available page, and which chapter/context currently owns the viewport in continuous STRIP mode.
 *
 * Extracted as pure functions so they can be unit-tested without a ViewModel.
 */

internal data class ActivePageContext(
        val mediaId: String,
        val url: String,
        val title: String,
        val coverUrl: String,
        val detail: GalleryDetail,
        val sourceRoot: String,
        val pageNumbers: List<Int>,
        val page: Int,
        val totalPages: Int,
        val bufferState: ReaderBufferState<LoadedReaderPage>,
    )

internal fun resolveActivePageContext(
    state: ReaderUiState,
    fallbackDetail: GalleryDetail,
    mediaId: String,
): ActivePageContext {
        val chapter = state.activeStripChapter
        return if (chapter != null) {
            ActivePageContext(
                mediaId = chapter.mediaId,
                url = chapter.url,
                title = chapter.title,
                coverUrl = chapter.detail.item.coverUrl,
                detail = chapter.detail,
                sourceRoot = chapter.sourceRoot,
                pageNumbers = chapter.pageNumbers,
                page = state.activeStripChapterPage ?: state.currentPage,
                totalPages = chapter.pageNumbers.size.coerceAtLeast(1),
                bufferState = chapter.bufferState,
            )
        } else {
            ActivePageContext(
                mediaId = mediaId,
                url = fallbackDetail.item.url,
                title = fallbackDetail.item.title,
                coverUrl = fallbackDetail.item.coverUrl,
                detail = fallbackDetail,
                sourceRoot = state.sourceRoot,
                pageNumbers = state.pageNumbers,
                page = state.currentPage,
                totalPages = state.totalPages.coerceAtLeast(1),
                bufferState = state.bufferState,
            )
        }
    }

internal const val WIDE_PAGE_ASPECT_RATIO = 1.25f

/** The viewport and every navigation input use the same ordered sheets, including sparse offline pages. */
internal class ReaderSpreadLayout(val sheets: List<List<Int>>) {
    fun sheetIndex(page: Int): Int = sheets.indexOfFirst { page in it }.coerceAtLeast(0)
    fun sheetFor(page: Int): List<Int> = sheets[sheetIndex(page)]
    fun adjacentPage(currentPage: Int, forward: Boolean): Int? =
        sheets.getOrNull(sheetIndex(currentPage) + if (forward) 1 else -1)?.first()
    fun boundaryPage(forward: Boolean): Int = if (forward) sheets.last().last() else sheets.first().first()
}

internal fun ReaderUiState.buildSpreadLayout(): ReaderSpreadLayout? {
    if (pageNumbers.isEmpty()) return null
    val widePages = if (effectiveSpread == 2 && preferences.spreadSoloWidePages) {
        pageAspectRatios.filterValues { it > WIDE_PAGE_ASPECT_RATIO }.keys
    } else {
        emptySet()
    }
    val shiftByOne = preferences.isSpreadShiftedByOne()
    if (effectiveSpread == 1 || widePages.isEmpty()) {
        return ReaderSpreadLayout(
            SpreadNavigator(
                pages = pageNumbers,
                spread = effectiveSpread,
                combineCover = preferences.combineCover,
                shiftByOne = shiftByOne,
            ).sheets,
        )
    }
    val sheets = buildList {
        var index = 0
        var shiftRun = shiftByOne
        while (index < pageNumbers.size) {
            val page = pageNumbers[index++]
            val solo = page in widePages || (page == 1 && !preferences.combineCover)
            val next = pageNumbers.getOrNull(index)
            if (solo || shiftRun || next == null || next in widePages) {
                add(listOf(page))
            } else {
                add(listOf(page, next))
                index++
            }
            // Each solo cover or wide scan starts a new run of facing pages.
            shiftRun = solo && shiftByOne
        }
    }
    return ReaderSpreadLayout(sheets)
}

internal fun nearestPageIn(pages: List<Int>, target: Int): Int {
        if (pages.isEmpty()) return 1
        val idx = pages.binarySearch(target)
        if (idx >= 0) return pages[idx]
        val insert = (-idx - 1).coerceIn(0, pages.lastIndex)
        return pages[insert]
    }

internal fun resolveInitialPage(
        requestedStartPage: Int,
        pageNumbers: List<Int>,
        startPosition: ReaderStartPosition,
        savedProgress: ReadingProgress?,
    ): Int {
        if (pageNumbers.isEmpty()) return 1
        if (requestedStartPage > 0) return nearestPageIn(pageNumbers, requestedStartPage)
        val target = when {
            startPosition == ReaderStartPosition.LAST -> pageNumbers.last()
            startPosition == ReaderStartPosition.FIRST -> pageNumbers.first()
            savedProgress != null && !savedProgress.completed && savedProgress.currentPage in pageNumbers ->
                savedProgress.currentPage
            else -> pageNumbers.first()
        }
        return nearestPageIn(pageNumbers, target)
    }
