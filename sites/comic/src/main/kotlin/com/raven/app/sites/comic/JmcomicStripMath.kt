package com.raven.app.sites.comic

import com.raven.app.core.common.RustParsers
import com.raven.app.core.sitespi.ImageUnscrambler
import com.raven.app.core.sitespi.StripSlice

internal object JmcomicStripMath : ImageUnscrambler {
    override fun computeStripCount(chapterId: Long, scrambleId: Long, filenameStem: String): Int =
        checkNotNull(RustParsers.request(744, {
            int(0)
            long(chapterId)
            long(scrambleId)
            text(filenameStem)
        }) { int() }) { "Strip count unavailable" }

    override fun computeSlicePlan(imageHeight: Int, stripCount: Int): List<StripSlice> {
        require(imageHeight > 0 && (stripCount == 0 || stripCount in 2..minOf(imageHeight, 20)))
        return checkNotNull(RustParsers.request(744, {
            int(1)
            int(imageHeight)
            int(stripCount)
        }) {
            List(count(3 * Int.SIZE_BYTES)) { StripSlice(int(), int(), int()) }
        }) { "Strip layout unavailable" }
    }
}
