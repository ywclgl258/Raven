package com.raven.app.feature.reader

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import com.raven.app.core.media.reader.PanOffset
import com.raven.app.core.media.reader.ReaderGeometry
import com.raven.app.core.model.ReaderFit
import kotlinx.coroutines.flow.SharedFlow

@Composable
internal fun StripScrollNavigation(
    uiState: ReaderUiState,
    events: SharedFlow<ReaderEvent>,
    stripEntries: List<StripFeedEntry>,
    listState: LazyListState,
    pageNumbers: List<Int>,
    transform: ReaderZoomState,
    keyboardZoomSteps: SharedFlow<Float>,
    onInteractionChanged: (Boolean) -> Unit,
    onConsumePendingOffset: () -> Unit,
) {
    val currentOnInteraction by rememberUpdatedState(onInteractionChanged)
    val currentEntries by rememberUpdatedState(stripEntries)
    val isZoomed by remember(transform) { derivedStateOf { transform.zoom > ReaderGeometry.MIN_ZOOM + 0.01f } }

    LaunchedEffect(listState) {
        snapshotFlow { isZoomed || listState.isScrollInProgress }.collect { currentOnInteraction(it) }
    }

    LaunchedEffect(keyboardZoomSteps) {
        keyboardZoomSteps.collect { step ->
            transform.doubleTapAnimJob?.cancel()
            transform.zoom = ReaderGeometry.clampZoom(transform.zoom + step)
            transform.pan = clampReaderViewportPan(transform.pan, transform.viewportSize, ReaderFit.WIDTH, transform.zoom)
        }
    }

    // Restore exact pixel offset when returning to STRIP mode or initial resume.
    LaunchedEffect(uiState.pendingStripRestoreOffsetPx, pageNumbers) {
        val pendingOffset = uiState.pendingStripRestoreOffsetPx ?: return@LaunchedEffect
        val idx = pageNumbers.indexOf(uiState.currentPage).coerceAtLeast(0)
        listState.scrollToItem(idx, pendingOffset.coerceAtLeast(0))
        onConsumePendingOffset()
    }

    // Programmatic jump-to-page handler.
    LaunchedEffect(events) {
        events.collect { event ->
            if (event is ReaderEvent.ScrollToPage) {
                val idx = resolveStripIndex(currentEntries, event.chapterId, event.page)
                if (idx >= 0) {
                    transform.doubleTapAnimJob?.cancel()
                    transform.zoom = ReaderGeometry.MIN_ZOOM
                    transform.pan = PanOffset.ZERO
                    listState.scrollToItem(idx, event.scrollOffsetPx.coerceAtLeast(0))
                }
            }
        }
    }
}
