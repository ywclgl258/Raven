package com.raven.app.feature.reader

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.nestedscroll.nestedScroll
import com.raven.app.core.model.ReaderFit

@Composable
internal fun StripReaderFrame(
    uiState: ReaderUiState,
    content: ReaderStripContent,
    actions: ReaderStripActions,
    environment: ReaderStripEnvironment,
) {
    val flingGuard = remember(content.listState) { FlingBrakeTapGuard() }
    ObserveLazyListFlingBrake(content.listState, flingGuard)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .clipToBounds()
            .nestedScroll(environment.chapterPull)
            .observeFlingBrakePointerDown(flingGuard)
            .readerCanvasGestures(
                key = Unit, transform = content.transform,
                geometry = ReaderCanvasGestureGeometry(ReaderFit.WIDTH, 0),
                onTap = { if (!flingGuard.consumeTap()) actions.onSingleTap() }, anchorDoubleTap = true,
                onVerticalOverflow = { delta -> content.listState.dispatchRawDelta(delta) },
            ),
    ) {
        StripReaderListings(
            uiState, actions, content.transform, content.isZoomed,
            content.stripEntries, content.appendedChapterMap, content.listState, content.stripAutoScrollEnabled,
            content.nextChapter, content.colorFilter, environment.colors, environment.canvas,
        )
        StripPullHint(content.nextChapter, environment.chapterPull, environment.colors)
    }
}
