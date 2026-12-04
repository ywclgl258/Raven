package com.raven.app.sites.comic

import com.raven.app.core.sitespi.StripSlice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class JmcomicStripMathTest {
    @Test
    fun `jmcomic strip math matches exact threshold rules and lossless slice geometry`() {
        // Below scrambleId -> 0
        assertEquals(0, JmcomicStripMath.computeStripCount(chapterId = 200_000L, scrambleId = 220_980L, filenameStem = "00001"))
        // Between scrambleId and 268850 -> fixed 10
        assertEquals(10, JmcomicStripMath.computeStripCount(chapterId = 250_000L, scrambleId = 220_980L, filenameStem = "00001"))

        // Between 268850 and 421926 -> even value in 2..20
        val countMid = JmcomicStripMath.computeStripCount(chapterId = 350_000L, scrambleId = 220_980L, filenameStem = "00001")
        assertTrue("Expected even in 2..20, got $countMid", countMid in 2..20 && countMid % 2 == 0)

        // >= 421926 -> even value in 2..16
        val countModern = JmcomicStripMath.computeStripCount(chapterId = 500_000L, scrambleId = 220_980L, filenameStem = "00001")
        assertTrue("Expected even in 2..16, got $countModern", countModern in 2..16 && countModern % 2 == 0)

        // Verify exact slice geometry for height=103, strips=4 (stripHeight=25, remainder=3)
        val slices = JmcomicStripMath.computeSlicePlan(imageHeight = 103, stripCount = 4)
        assertEquals(4, slices.size)
        // index 0: bottom of source [75, 103) (height 28 = 25+3) -> top of dest [0, 28)
        assertEquals(StripSlice(sourceTop = 75, destinationTop = 0, height = 28), slices[0])
        assertEquals(StripSlice(sourceTop = 50, destinationTop = 28, height = 25), slices[1])
        assertEquals(StripSlice(sourceTop = 25, destinationTop = 53, height = 25), slices[2])
        assertEquals(StripSlice(sourceTop = 0, destinationTop = 78, height = 25), slices[3])

        // Total height coverage invariant
        assertEquals(103, slices.sumOf { it.height })

        // Unstripped images keep their original geometry.
        assertEquals(
            listOf(StripSlice(sourceTop = 0, destinationTop = 0, height = 100)),
            JmcomicStripMath.computeSlicePlan(imageHeight = 100, stripCount = 0),
        )
        assertEquals(
            IllegalArgumentException::class.java,
            runCatching { JmcomicStripMath.computeSlicePlan(imageHeight = 0, stripCount = 4) }.exceptionOrNull()?.javaClass,
        )
    }
}
