package com.raven.app.feature.reader

import com.raven.app.core.model.ReaderColorFilter
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderColorFilterMathTest {
    @Test
    fun `off and zero intensity skip the color filter`() {
        assertNull(ReaderColorFilterMath.matrixFor(ReaderColorFilter.NONE, 100))
        assertNull(ReaderColorFilterMath.matrixFor(ReaderColorFilter.GRAYSCALE, 0))
        assertNull(ReaderColorFilterMath.matrixFor(ReaderColorFilter.INVERT, -10))
    }

    @Test
    fun `grayscale uses luminance and preserves alpha`() {
        val result = filtered(ReaderColorFilter.GRAYSCALE, 100, 200f, 100f, 50f, 73f)

        assertArrayEquals(floatArrayOf(117.65f, 117.65f, 117.65f, 73f), result, TOLERANCE)
    }

    @Test
    fun `invert blends linearly and clamps intensity`() {
        assertArrayEquals(
            floatArrayOf(235f, 175f, 55f, 73f),
            filtered(ReaderColorFilter.INVERT, 150, 20f, 80f, 200f, 73f),
            TOLERANCE,
        )
        assertArrayEquals(
            floatArrayOf(73.75f, 103.75f, 163.75f, 73f),
            filtered(ReaderColorFilter.INVERT, 25, 20f, 80f, 200f, 73f),
            TOLERANCE,
        )
    }

    @Test
    fun `warm filter reduces the blue component and leaves alpha unchanged`() {
        val result = filtered(ReaderColorFilter.WARM_EYE_CARE, 100, 200f, 200f, 200f, 73f)

        assertTrue(result[0] > result[1] && result[1] > result[2])
        assertArrayEquals(floatArrayOf(212f, 193f, 156f, 73f), result, TOLERANCE)
    }

    private fun filtered(filter: ReaderColorFilter, intensity: Int, r: Float, g: Float, b: Float, a: Float): FloatArray {
        val matrix = checkNotNull(ReaderColorFilterMath.matrixFor(filter, intensity))
        return FloatArray(4) { row ->
            val offset = row * 5
            matrix[offset] * r + matrix[offset + 1] * g + matrix[offset + 2] * b + matrix[offset + 3] * a + matrix[offset + 4]
        }
    }

    private companion object {
        const val TOLERANCE = 0.001f
    }
}
