package com.raven.app.feature.reader

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.nestedscroll.nestedScroll
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.ReaderFit

@Composable
internal fun StripReaderFrame(
    uiState: ReaderUiState,
    onSingleTap: () -> Unit,
    onRetryPage: (chapterMediaId: String, pageNumber: Int) -> Unit,
    onRetryAppendChapter: () -> Unit,
    transform: ReaderZoomState,
    isZoomed: Boolean,
    stripEntries: List<StripFeedEntry>,
    appendedChapterMap: Map<String, SerialStripChapter>,
    listState: LazyListState,
    stripAutoScrollEnabled: Boolean,
    nextChapter: MediaItem?,
    colorFilter: ColorFilter?,
    chapterPull: StripChapterPullConnection,
    colors: RavenExtendedColors,
    canvas: Color,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .clipToBounds()
            .nestedScroll(chapterPull)
            .readerCanvasGestures(
                key = Unit, transform = transform,
                geometry = ReaderCanvasGestureGeometry(ReaderFit.WIDTH, 0),
                onTap = { onSingleTap() }, anchorDoubleTap = true,
            ),
    ) {
        StripReaderListings(
            uiState, onRetryPage, onRetryAppendChapter, transform, isZoomed, stripEntries,
            appendedChapterMap, listState, stripAutoScrollEnabled, nextChapter, colorFilter,
            colors, canvas,
        )
        StripPullHint(nextChapter, chapterPull, colors)
    }
}
