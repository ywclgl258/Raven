package com.raven.app.feature.reader

import com.raven.app.core.common.RustParsers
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
    val sheets = checkNotNull(RustParsers.request(89, {
        text("SPREAD_LAYOUT")
        flag(preferences.combineCover)
        flag(shiftByOne)
        int(pageNumbers.size)
        pageNumbers.forEach { page ->
            int(page)
            flag(page in widePages)
        }
    }) {
        List(count(Int.SIZE_BYTES)) {
            List(count(Int.SIZE_BYTES)) { int() }
        }
    }) { "Rust reader spread layout (op 89) unavailable" }
    return ReaderSpreadLayout(sheets)
}

internal fun nearestPageIn(pages: List<Int>, target: Int): Int =
    checkNotNull(RustParsers.request(89, {
        text("NEAREST_PAGE")
        int(target)
        int(pages.size)
        pages.forEach(::int)
    }) { int() }) { "Rust reader nearest page (op 89) unavailable" }

internal fun resolveInitialPage(
    requestedStartPage: Int,
    pageNumbers: List<Int>,
    startPosition: ReaderStartPosition,
    savedProgress: ReadingProgress?,
): Int = checkNotNull(RustParsers.request(89, {
    text("INITIAL_PAGE")
    int(requestedStartPage)
    text(startPosition.name)
    flag(savedProgress != null)
    flag(savedProgress?.completed == true)
    int(savedProgress?.currentPage ?: 0)
    int(pageNumbers.size)
    pageNumbers.forEach(::int)
}) { int() }) { "Rust reader initial page (op 89) unavailable" }
