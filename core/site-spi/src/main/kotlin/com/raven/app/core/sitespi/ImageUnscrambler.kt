package com.raven.app.core.sitespi

data class StripSlice(
    val sourceTop: Int,
    val destinationTop: Int,
    val height: Int,
)

/** Pure Kotlin geometry contract for site-specific scrambled gallery pages. */
interface ImageUnscrambler {
    fun computeStripCount(chapterId: Long, scrambleId: Long, filenameStem: String): Int

    /** Resolve source and destination strips. Implementations validate their format's strip-count rules. */
    fun computeSlicePlan(imageHeight: Int, stripCount: Int): List<StripSlice>

    data object None : ImageUnscrambler {
        override fun computeStripCount(chapterId: Long, scrambleId: Long, filenameStem: String): Int = 0
        override fun computeSlicePlan(imageHeight: Int, stripCount: Int): List<StripSlice> =
            if (imageHeight <= 0) emptyList() else listOf(StripSlice(0, 0, imageHeight))
    }
}
