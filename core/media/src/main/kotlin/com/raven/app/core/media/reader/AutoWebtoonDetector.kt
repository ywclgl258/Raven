package com.raven.app.core.media.reader

/** Page pixel dimensions used by [AutoWebtoonDetector] to compute `height / width`. */
data class PageDimensions(
    val width: Int,
    val height: Int,
) {
    val heightToWidthRatio: Float?
        get() = if (width > 0 && height > 0) height.toFloat() / width.toFloat() else null
}

/**
 * Pure-Kotlin detector for vertical-strip webtoons/manhwa.
 *
 * Inspects up to the first [DEFAULT_SAMPLE_PAGE_COUNT] (3) valid pages and classifies a work as
 * a webtoon when the median `height / width` ratio meets or exceeds
 * [WEBTOON_HEIGHT_TO_WIDTH_THRESHOLD] (`1.85f`). Using the median prevents a single standard-ratio
 * cover page from suppressing webtoon detection, and also prevents a single tall splice from
 * falsely triggering strip mode on standard manga.
 */
object AutoWebtoonDetector {
    const val WEBTOON_HEIGHT_TO_WIDTH_THRESHOLD: Float = 1.85f
    const val DEFAULT_SAMPLE_PAGE_COUNT: Int = 3

    fun isWebtoon(
        dimensions: List<PageDimensions>,
        samplePageCount: Int = DEFAULT_SAMPLE_PAGE_COUNT,
        threshold: Float = WEBTOON_HEIGHT_TO_WIDTH_THRESHOLD,
    ): Boolean {
        val ratios = dimensions
            .asSequence()
            .mapNotNull { it.heightToWidthRatio }
            .filter { it.isFinite() && it > 0f }
            .take(samplePageCount.coerceAtLeast(1))
            .toList()
        return isWebtoonFromHeightToWidthRatios(ratios, samplePageCount, threshold)
    }

    /**
     * Evaluates ordered `(pageNumber -> width / height)` ratios (the convention used by
     * `ReaderBufferState.ratios`) by inverting valid entries into `H / W` and taking the first
     * [samplePageCount] valid pages in ascending page order.
     */
    fun isWebtoonFromWidthToHeightRatios(
        pageWidthToHeightRatios: Map<Int, Float>,
        samplePageCount: Int = DEFAULT_SAMPLE_PAGE_COUNT,
        threshold: Float = WEBTOON_HEIGHT_TO_WIDTH_THRESHOLD,
    ): Boolean {
        val heightToWidth = pageWidthToHeightRatios.entries
            .asSequence()
            .sortedBy { it.key }
            .mapNotNull { (_, widthOverHeight) ->
                if (widthOverHeight.isFinite() && widthOverHeight > 0f) 1f / widthOverHeight else null
            }
            .take(samplePageCount.coerceAtLeast(1))
            .toList()
        return isWebtoonFromHeightToWidthRatios(heightToWidth, samplePageCount, threshold)
    }

    fun isWebtoonFromHeightToWidthRatios(
        heightToWidthRatios: List<Float>,
        samplePageCount: Int = DEFAULT_SAMPLE_PAGE_COUNT,
        threshold: Float = WEBTOON_HEIGHT_TO_WIDTH_THRESHOLD,
    ): Boolean {
        val valid = heightToWidthRatios
            .asSequence()
            .filter { it.isFinite() && it > 0f }
            .take(samplePageCount.coerceAtLeast(1))
            .toList()
        val median = medianHeightToWidthRatio(valid) ?: return false
        return median >= threshold
    }

    fun medianHeightToWidthRatio(heightToWidthRatios: List<Float>): Float? {
        val valid = heightToWidthRatios.filter { it.isFinite() && it > 0f }.sorted()
        if (valid.isEmpty()) return null
        val mid = valid.size / 2
        return if (valid.size % 2 == 1) valid[mid] else (valid[mid - 1] + valid[mid]) / 2f
    }
}
