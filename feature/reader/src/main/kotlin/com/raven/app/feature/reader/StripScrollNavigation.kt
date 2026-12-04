package com.raven.app.feature.reader

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import com.raven.app.core.media.reader.PanOffset
import com.raven.app.core.media.reader.ReaderGeometry
import com.raven.app.core.model.ReaderFit
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.first

/** Identity distinguishes successive jumps to the same page and offset. */
internal class StripScrollRequest(val target: ReaderEvent.ScrollToPage) {
    var applied = false
}

@Composable
internal fun StripScrollNavigation(
    listState: LazyListState,
    transform: ReaderZoomState,
    keyboardZoomSteps: SharedFlow<Float>,
    onInteractionChanged: (Boolean) -> Unit,
) {
    val currentOnInteraction by rememberUpdatedState(onInteractionChanged)
    LaunchedEffect(listState, transform) {
        snapshotFlow { transform.zoom > ReaderGeometry.MIN_ZOOM + 0.01f || listState.isScrollInProgress }
            .collect { currentOnInteraction(it) }
    }

    LaunchedEffect(keyboardZoomSteps, transform) {
        keyboardZoomSteps.collect { step ->
            transform.doubleTapAnimJob?.cancel()
            transform.zoom = ReaderGeometry.clampZoom(transform.zoom + step)
            transform.pan = clampReaderViewportPan(transform.pan, transform.viewportSize, ReaderFit.WIDTH, transform.zoom)
        }
    }
}

internal suspend fun applyStripScrollRequest(
    request: StripScrollRequest?,
    listState: LazyListState,
    transform: ReaderZoomState,
    entries: () -> List<StripFeedEntry>,
): String? {
    if (request == null || request.applied) return null
    val target = request.target
    val index = snapshotFlow { resolveStripIndex(entries(), target.chapterId, target.page) }.first { it >= 0 }
    val pageKey = entries()[index].key
    transform.doubleTapAnimJob?.cancel()
    transform.zoom = ReaderGeometry.MIN_ZOOM
    transform.pan = PanOffset.ZERO
    val before = listState.layoutInfo
    listState.requestScrollToItem(index, target.scrollOffsetPx.coerceAtLeast(0))
    snapshotFlow { listState.layoutInfo }.first { it !== before }
    return pageKey
}
