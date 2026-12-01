package com.raven.app.feature.reader

import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.ui.unit.IntSize
import com.raven.app.core.media.reader.PanOffset
import com.raven.app.core.media.reader.ReaderGeometry
import com.raven.app.core.model.ReaderFit

internal fun clampReaderViewportPan(
    pan: PanOffset,
    viewport: IntSize,
    fit: ReaderFit,
    zoom: Float,
    cropPercent: Int = 0,
): PanOffset {
    if (viewport.width <= 0 || viewport.height <= 0) return PanOffset.ZERO
    val limit = ReaderGeometry.computePanLimit(
        bitmapWidth = viewport.width,
        bitmapHeight = viewport.height,
        containerWidth = viewport.width,
        containerHeight = viewport.height,
        fit = fit,
        cropPercent = cropPercent,
        zoom = zoom,
    )
    return ReaderGeometry.clampPan(pan, limit)
}
