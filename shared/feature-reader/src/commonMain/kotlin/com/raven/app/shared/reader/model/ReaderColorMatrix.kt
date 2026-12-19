package com.raven.app.shared.reader.model

import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix

private const val MATRIX_SIZE: Int = 20

private val IDENTITY_MATRIX: FloatArray = floatArrayOf(
    1f, 0f, 0f, 0f, 0f,
    0f, 1f, 0f, 0f, 0f,
    0f, 0f, 1f, 0f, 0f,
    0f, 0f, 0f, 1f, 0f,
)

private val WARM_EYE_CARE_TARGET: FloatArray = floatArrayOf(
    1f, 0f, 0f, 0f, 10f,
    0f, 0.94f, 0f, 0f, 2f,
    0f, 0f, 0.78f, 0f, -12f,
    0f, 0f, 0f, 1f, 0f,
)

private val GRAYSCALE_TARGET: FloatArray = floatArrayOf(
    0.2126f, 0.7152f, 0.0722f, 0f, 0f,
    0.2126f, 0.7152f, 0.0722f, 0f, 0f,
    0.2126f, 0.7152f, 0.0722f, 0f, 0f,
    0f, 0f, 0f, 1f, 0f,
)

private val INVERT_TARGET: FloatArray = floatArrayOf(
    -1f, 0f, 0f, 0f, 255f,
    0f, -1f, 0f, 0f, 255f,
    0f, 0f, -1f, 0f, 255f,
    0f, 0f, 0f, 1f, 0f,
)

/**
 * Computes the interpolated 4x5 color matrix array for [filter] at [intensity] (`0..100`).
 * Returns `null` when no color filter should be applied (`NONE` or intensity `0`).
 */
fun buildReaderColorMatrixValues(
    filter: ReaderColorFilter,
    intensity: Int,
): FloatArray? {
    val clamped = intensity.coerceIn(0, 100)
    if (filter == ReaderColorFilter.NONE || clamped == 0) return null
    val target = when (filter) {
        ReaderColorFilter.NONE -> return null
        ReaderColorFilter.WARM_EYE_CARE -> WARM_EYE_CARE_TARGET
        ReaderColorFilter.GRAYSCALE -> GRAYSCALE_TARGET
        ReaderColorFilter.INVERT -> INVERT_TARGET
    }
    val factor = clamped / 100f
    return FloatArray(MATRIX_SIZE) { index ->
        IDENTITY_MATRIX[index] + (target[index] - IDENTITY_MATRIX[index]) * factor
    }
}

/** Builds a Compose [ColorFilter] for [filter] interpolated by [intensity] (`0..100`). */
fun buildReaderColorFilter(
    filter: ReaderColorFilter,
    intensity: Int,
): ColorFilter? {
    val values = buildReaderColorMatrixValues(filter, intensity) ?: return null
    return ColorFilter.colorMatrix(ColorMatrix(values))
}
