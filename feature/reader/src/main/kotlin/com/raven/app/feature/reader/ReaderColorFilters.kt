package com.raven.app.feature.reader

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import com.raven.app.core.model.ReaderColorFilter
import com.raven.app.core.model.ReaderPreferences

/**
 * Pure color-matrix math for the reader's eye-care filters.
 *
 * Matrices are 4x5 row-major `FloatArray(20)` values matching
 * `android.graphics.ColorMatrix` / `ColorFilter.colorMatrix`. They are applied on the draw
 * stage only, so switching filters never re-decodes or copies a page bitmap.
 */
internal object ReaderColorFilterMath {
    private const val INTENSITY_MAX = 100
    private const val MATRIX_SIZE = 20

    private val IDENTITY = floatArrayOf(
        1f, 0f, 0f, 0f, 0f,
        0f, 1f, 0f, 0f, 0f,
        0f, 0f, 1f, 0f, 0f,
        0f, 0f, 0f, 1f, 0f,
    )

    // BT.709 luma weights keep anti-aliased text edges neutral instead of color-fringed.
    private val GRAYSCALE = floatArrayOf(
        0.2126f, 0.7152f, 0.0722f, 0f, 0f,
        0.2126f, 0.7152f, 0.0722f, 0f, 0f,
        0.2126f, 0.7152f, 0.0722f, 0f, 0f,
        0f, 0f, 0f, 1f, 0f,
    )

    private val INVERT = floatArrayOf(
        -1f, 0f, 0f, 0f, 255f,
        0f, -1f, 0f, 0f, 255f,
        0f, 0f, -1f, 0f, 255f,
        0f, 0f, 0f, 1f, 0f,
    )

    // Warm paper tone: lift reds, keep greens, pull blue back to cut cold LED glare.
    private val WARM_EYE_CARE = floatArrayOf(
        1.02f, 0f, 0f, 0f, 8f,
        0f, 0.95f, 0f, 0f, 3f,
        0f, 0f, 0.78f, 0f, 0f,
        0f, 0f, 0f, 1f, 0f,
    )

    fun clampIntensity(percent: Int): Int = percent.coerceIn(0, INTENSITY_MAX)

    /**
     * Returns the 20-float matrix for [filter] at [intensityPercent], or `null` when the draw
     * stage can skip the filter entirely (`NONE` or `0%` strength).
     */
    fun matrixFor(filter: ReaderColorFilter, intensityPercent: Int): FloatArray? {
        val t = clampIntensity(intensityPercent).toFloat() / INTENSITY_MAX
        if (t <= 0f) return null
        val target = when (filter) {
            ReaderColorFilter.NONE -> return null
            ReaderColorFilter.WARM_EYE_CARE -> WARM_EYE_CARE
            ReaderColorFilter.GRAYSCALE -> GRAYSCALE
            ReaderColorFilter.INVERT -> INVERT
        }
        if (t >= 1f) return target.copyOf()
        return FloatArray(MATRIX_SIZE) { index -> IDENTITY[index] + (target[index] - IDENTITY[index]) * t }
    }
}

private fun readerColorFilterFor(filter: ReaderColorFilter, intensityPercent: Int): ColorFilter? {
    val matrix = ReaderColorFilterMath.matrixFor(filter, intensityPercent) ?: return null
    return ColorFilter.colorMatrix(ColorMatrix(matrix))
}

/** Remembered variant so recomposition never allocates a new `ColorMatrixColorFilter`. */
@Composable
internal fun rememberReaderColorFilter(preferences: ReaderPreferences): ColorFilter? =
    remember(preferences.colorFilter, preferences.colorFilterIntensity) {
        readerColorFilterFor(preferences.colorFilter, preferences.colorFilterIntensity)
    }

internal fun readerColorFilterLabel(filter: ReaderColorFilter): String = when (filter) {
    ReaderColorFilter.NONE -> "关闭"
    ReaderColorFilter.WARM_EYE_CARE -> "暖色护眼"
    ReaderColorFilter.GRAYSCALE -> "黑白"
    ReaderColorFilter.INVERT -> "反色"
}
