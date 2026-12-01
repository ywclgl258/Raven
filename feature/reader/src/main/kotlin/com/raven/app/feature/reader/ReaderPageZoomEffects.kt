package com.raven.app.feature.reader

import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import com.raven.app.core.media.reader.PanOffset
import com.raven.app.core.media.reader.ReaderGeometry
import com.raven.app.core.media.reader.SourceCropBounds
import com.raven.app.core.model.ReaderFit
import kotlinx.coroutines.flow.SharedFlow

@Composable
internal fun PageZoomEffects(
    transform: ReaderZoomState,
    pageKey: Any,
    fit: ReaderFit,
    cropPercent: Int,
    source: SourceCropBounds?,
    keyboardZoomSteps: SharedFlow<Float>?,
    onZoomedChanged: (Boolean) -> Unit,
) {
    val currentFit by rememberUpdatedState(fit)
    val currentCrop by rememberUpdatedState(cropPercent)
    val currentSource by rememberUpdatedState(source)
    val currentOnZoomedChanged by rememberUpdatedState(onZoomedChanged)

    val isZoomed by remember(pageKey) { derivedStateOf { transform.zoom > ReaderGeometry.MIN_ZOOM + 0.01f } }

    // Always notify parent when leaving a page or resetting transform.zoom.
    LaunchedEffect(pageKey) {
        transform.doubleTapAnimJob?.cancel()
        transform.zoom = ReaderGeometry.MIN_ZOOM
        transform.pan = PanOffset.ZERO
        currentOnZoomedChanged(false)
    }

    LaunchedEffect(isZoomed) {
        currentOnZoomedChanged(isZoomed)
    }

    LaunchedEffect(keyboardZoomSteps) {
        keyboardZoomSteps?.collect { step ->
            val currentBounds = currentSource ?: return@collect
            if (transform.viewportSize.width <= 0 || transform.viewportSize.height <= 0) return@collect
            transform.doubleTapAnimJob?.cancel()
            transform.zoom = ReaderGeometry.clampZoom(transform.zoom + step)
            val limit = ReaderGeometry.computePanLimit(
                bitmapWidth = currentBounds.width,
                bitmapHeight = currentBounds.height,
                containerWidth = transform.viewportSize.width,
                containerHeight = transform.viewportSize.height,
                fit = currentFit,
                cropPercent = currentCrop,
                zoom = transform.zoom,
            )
            transform.pan = ReaderGeometry.clampPan(transform.pan, limit)
        }
    }

    // Re-clamp transform.pan if fit, crop, or viewport dimensions change while zoomed.
    LaunchedEffect(fit, cropPercent, transform.viewportSize, source) {
        if (source != null && transform.viewportSize.width > 0 && transform.viewportSize.height > 0) {
            transform.doubleTapAnimJob?.cancel()
            val limit = ReaderGeometry.computePanLimit(
                bitmapWidth = source.width,
                bitmapHeight = source.height,
                containerWidth = transform.viewportSize.width,
                containerHeight = transform.viewportSize.height,
                fit = fit,
                cropPercent = cropPercent,
                zoom = transform.zoom,
            )
            transform.pan = ReaderGeometry.clampPan(transform.pan, limit)
        }
    }
}

@Composable
internal fun SpreadZoomEffects(
    transform: ReaderZoomState,
    sheetKey: Any,
    cropPercent: Int,
    keyboardZoomSteps: SharedFlow<Float>?,
    onZoomedChanged: (Boolean) -> Unit,
) {
    val currentCrop by rememberUpdatedState(cropPercent)
    val currentOnZoomedChanged by rememberUpdatedState(onZoomedChanged)

    val isZoomed by remember(sheetKey) { derivedStateOf { transform.zoom > ReaderGeometry.MIN_ZOOM + 0.01f } }

    LaunchedEffect(sheetKey) {
        transform.doubleTapAnimJob?.cancel()
        transform.zoom = ReaderGeometry.MIN_ZOOM
        transform.pan = PanOffset.ZERO
        currentOnZoomedChanged(false)
    }

    LaunchedEffect(isZoomed) {
        currentOnZoomedChanged(isZoomed)
    }

    LaunchedEffect(keyboardZoomSteps) {
        keyboardZoomSteps?.collect { step ->
            transform.doubleTapAnimJob?.cancel()
            transform.zoom = ReaderGeometry.clampZoom(transform.zoom + step)
            transform.pan = clampReaderViewportPan(transform.pan, transform.viewportSize, ReaderFit.HEIGHT, transform.zoom, currentCrop)
        }
    }
}
