package com.raven.app.feature.reader

import androidx.compose.runtime.getValue
import com.raven.app.core.common.RustParsers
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
): List<LogicalReaderPage> = checkNotNull(RustParsers.request(89, {
    text("LOGICAL_PAGES")
    flag(autoSplitWidePages)
    int(pageNumbers.size)
    pageNumbers.forEach { page ->
        val ratio = pageAspectRatios[page]
        int(page)
        flag(ratio != null && ratio > WIDE_PAGE_ASPECT_RATIO)
    }
}) {
    List(count(2 * Int.SIZE_BYTES)) {
        val page = int()
        val half = when (int()) {
            0 -> WidePageHalf.FULL
            1 -> WidePageHalf.FIRST_HALF
            2 -> WidePageHalf.SECOND_HALF
            else -> throw IllegalArgumentException("Unknown wide page half")
        }
        LogicalReaderPage(page, half)
    }
}) { "Rust reader logical pages (op 89) unavailable" }

internal fun findLogicalPageIndex(
    logicalPages: List<LogicalReaderPage>,
    pageNumber: Int,
    preferredHalf: WidePageHalf,
): Int = checkNotNull(RustParsers.request(89, {
    text("FIND_LOGICAL_PAGE")
    int(pageNumber)
    int(preferredHalf.ordinal)
    int(logicalPages.size)
    logicalPages.forEach { item ->
        int(item.pageNumber)
        int(item.half.ordinal)
    }
}) { int() }) { "Rust reader logical page index (op 89) unavailable" }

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
): Int? = checkNotNull(RustParsers.request(89, {
    text("SPREAD_REALIGN")
    int(currentPage)
    int(pagerIndex)
    flag(isUserScrolling)
    int(sheets.size)
    sheets.forEach { sheet ->
        int(sheet.size)
        sheet.forEach(::int)
    }
}) {
    val target = int()
    require(if (sheets.isEmpty()) target == -1 else target in -1 until sheets.size)
    target
}) { "Rust reader spread realignment (op 89) unavailable" }.takeIf { it >= 0 }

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
    checkNotNull(RustParsers.request(89, {
        text("SPREAD_RTL")
        flag(explicitRtl != null)
        flag(explicitRtl == true)
        text(language.orEmpty())
    }) { flag() }) { "Rust reader spread direction (op 89) unavailable" }

internal fun isJapaneseReadingLanguage(language: String?): Boolean =
    resolveSpreadRtl(explicitRtl = null, language = language)

/**
 * Display order of a facing-page sheet. `SpreadNavigator` always emits ascending pairs so
 * navigation stays page-based; RTL only mirrors the rendered columns, keeping the low page on
 * the right while `combineCover` / `spreadPageShift` solo covers stay solo.
 */
internal fun spreadRenderPages(sheet: List<Int>, rtl: Boolean): List<Int> =
    if (rtl && sheet.size == 2) sheet.reversed() else sheet

