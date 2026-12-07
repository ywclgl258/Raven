package com.raven.app

import android.graphics.Rect

/**
 * Pure Kotlin rectangle representation for PiP `sourceRectHint` normalization.
 */
data class PipRectBounds(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    val isValid: Boolean
        get() = right > left && bottom > top
}

/**
 * Pure Kotlin inputs for resolving API 26+ / API 31+ seamless Picture-in-Picture parameters.
 */
data class PipPolicyInput(
    val sdkInt: Int,
    val isPlaying: Boolean,
    val isLocked: Boolean,
    val canExposePlayback: Boolean,
    val documentPickerOpen: Boolean,
    val suppressAutoPipOnce: Boolean,
    val backgroundAudioPlayback: Boolean,
    val autoPipEnabled: Boolean = true,
    val isInPipMode: Boolean,
    val rawSourceRect: PipRectBounds?,
    val viewportWidth: Int,
    val viewportHeight: Int,
)

/**
 * Pure Kotlin output governing `PictureInPictureParams.Builder` configuration.
 */
data class PipParamsPolicy(
    val supported: Boolean,
    val autoEnterEnabled: Boolean,
    val seamlessResizeEnabled: Boolean,
    val sourceRectHint: PipRectBounds?,
)

internal fun Rect.toPipRectBounds(): PipRectBounds =
    PipRectBounds(left = left, top = top, right = right, bottom = bottom)

internal fun PipRectBounds.toAndroidRect(): Rect =
    Rect(left, top, right, bottom)
