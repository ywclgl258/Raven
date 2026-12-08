package com.raven.app.feature.reader

import androidx.compose.runtime.getValue
import com.raven.app.core.model.ReaderPreferences

/** Half-page slice for `autoSplitWidePages` virtual logical pages in LTR/RTL paged modes. */
enum class WidePageHalf {
    FULL,
    FIRST_HALF,
    SECOND_HALF,
}

/**
 * Virtual logical page consumed uniformly by swipe (`HorizontalPager`), tap zones, volume keys,
 * keyboard arrows, and auto-page loop when `autoSplitWidePages` is active.
 */
data class LogicalReaderPage(
    val pageNumber: Int,
    val half: WidePageHalf = WidePageHalf.FULL,
) {
    val key: String
        get() = when (half) {
            WidePageHalf.FULL -> "$pageNumber"
            WidePageHalf.FIRST_HALF -> "${pageNumber}_h0"
            WidePageHalf.SECOND_HALF -> "${pageNumber}_h1"
        }

    fun badgeLabel(): String? = when (half) {
        WidePageHalf.FULL -> null
        WidePageHalf.FIRST_HALF -> "1/2"
        WidePageHalf.SECOND_HALF -> "2/2"
    }
}

internal fun buildLogicalPages(
    pageNumbers: List<Int>,
    pageAspectRatios: Map<Int, Float>,
    autoSplitWidePages: Boolean,
): List<LogicalReaderPage> {
    if (pageNumbers.isEmpty()) return emptyList()
    if (!autoSplitWidePages) {
        return pageNumbers.map { LogicalReaderPage(it, WidePageHalf.FULL) }
    }
    return buildList(pageNumbers.size + 4) {
        for (page in pageNumbers) {
            val ratio = pageAspectRatios[page]
            if (ratio != null && ratio > WIDE_PAGE_ASPECT_RATIO) {
                add(LogicalReaderPage(page, WidePageHalf.FIRST_HALF))
                add(LogicalReaderPage(page, WidePageHalf.SECOND_HALF))
            } else {
                add(LogicalReaderPage(page, WidePageHalf.FULL))
            }
        }
    }
}

internal fun findLogicalPageIndex(
    logicalPages: List<LogicalReaderPage>,
    pageNumber: Int,
    preferredHalf: WidePageHalf,
): Int {
    if (logicalPages.isEmpty()) return 0
    val exact = logicalPages.indexOfFirst { it.pageNumber == pageNumber && it.half == preferredHalf }
    if (exact >= 0) return exact
    val byPage = logicalPages.indexOfFirst { it.pageNumber == pageNumber }
    return if (byPage >= 0) byPage else 0
}

internal fun adjacentLogicalPage(
    logicalPages: List<LogicalReaderPage>,
    currentPage: Int,
    currentHalf: WidePageHalf,
    forward: Boolean,
): LogicalReaderPage? {
    if (logicalPages.isEmpty()) return null
    val idx = findLogicalPageIndex(logicalPages, currentPage, currentHalf)
    val nextIdx = idx + if (forward) 1 else -1
    return logicalPages.getOrNull(nextIdx)
}

/**
 * Pure alignment decision for `SpreadReaderViewport` when `sheets` reorders mid-reading
 * (e.g. after a preceding wide page finishes decoding). Returns the target sheet index to
 * scroll to under the realignment lock, or `null` if the pager is already aligned.
 */
internal fun resolveSpreadRealignmentTarget(
    sheets: List<List<Int>>,
    currentPage: Int,
    pagerIndex: Int,
    isUserScrolling: Boolean,
): Int? {
    if (sheets.isEmpty() || isUserScrolling) return null
    val targetIdx = sheets.indexOfFirst { currentPage in it }.coerceIn(0, sheets.lastIndex)
    return targetIdx.takeIf { it != pagerIndex }
}

/**
 * Effective shift-by-one flag uniting the persisted Wave 1 `spreadPageShift` column with
 * legacy `spreadPageOffset`.
 */
internal fun ReaderPreferences.isSpreadShiftedByOne(): Boolean =
    spreadPageShift != 0 || spreadPageOffset > 0

/**
 * Reading direction for `SPREAD` facing-page pairs.
 *
 * The reader mode itself has no direction, so RTL is resolved from the book language (Japanese
 * originals read right-to-left) unless the user explicitly picked a paged direction in this
 * session. Kept pure so the sheet geometry and tap-zone mirroring share one decision.
 */
internal fun resolveSpreadRtl(explicitRtl: Boolean?, language: String?): Boolean =
    explicitRtl ?: isJapaneseReadingLanguage(language)

internal fun isJapaneseReadingLanguage(language: String?): Boolean {
    val normalized = language?.trim()?.lowercase() ?: return false
    if (normalized.isEmpty()) return false
    return normalized.contains("japanese") || normalized.contains("日本語") ||
        normalized.contains("日文") || normalized == "ja" || normalized == "jp"
}

/**
 * Display order of a facing-page sheet. `SpreadNavigator` always emits ascending pairs so
 * navigation stays page-based; RTL only mirrors the rendered columns, keeping the low page on
 * the right while `combineCover` / `spreadPageShift` solo covers stay solo.
 */
internal fun spreadRenderPages(sheet: List<Int>, rtl: Boolean): List<Int> =
    if (rtl && sheet.size == 2) sheet.reversed() else sheet

