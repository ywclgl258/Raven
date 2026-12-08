package com.raven.app.feature.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.key
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.motion.ravenMotionFrameRate
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import com.raven.app.core.model.MediaItem

internal fun LazyListScope.stripReaderPages(
    uiState: ReaderUiState,
    onRetryPage: (chapterMediaId: String, pageNumber: Int) -> Unit,
    stripEntries: List<StripFeedEntry>,
    appendedChapterMap: Map<String, SerialStripChapter>,
    colorFilter: ColorFilter?,
    colors: RavenExtendedColors,
    canvas: Color,
) {
    items(
        items = stripEntries,
        key = { entry -> entry.key },
    ) { entry ->
        when (entry) {
            is StripFeedEntry.PrimaryPage -> {
                val loaded = uiState.bufferState.pages[entry.pageNumber]
                StripReaderPageItem(
                    pageNumber = entry.pageNumber,
                    loadedPage = loaded,
                    errorMessage = uiState.bufferState.errors[entry.pageNumber],
                    preservedAspectRatio = uiState.pageAspectRatios[entry.pageNumber],
                    cropPercent = uiState.preferences.cropPercent,
                    colorFilter = colorFilter,
                    autoTrim = uiState.pageTrim(entry.chapterId, entry.pageNumber, loaded?.bitmap),
                    onRetry = { onRetryPage(entry.chapterId, entry.pageNumber) },
                    canvasBackground = canvas,
                )
            }
            is StripFeedEntry.ChapterDivider -> {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(canvas)
                        .padding(horizontal = 24.dp, vertical = 22.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    HorizontalDivider(
                        modifier = Modifier.weight(1f),
                        color = colors.hairline,
                    )
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = entry.title,
                            style = MaterialTheme.typography.labelLarge,
                            color = colors.inkPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "下一话 · 共 ${entry.pageCount} 页",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.inkTertiary,
                        )
                    }
                    HorizontalDivider(
                        modifier = Modifier.weight(1f),
                        color = colors.hairline,
                    )
                }
            }
            is StripFeedEntry.AppendedPage -> {
                val chapter = appendedChapterMap[entry.chapterId]
                val loaded = chapter?.bufferState?.pages?.get(entry.pageNumber)
                StripReaderPageItem(
                    pageNumber = entry.pageNumber,
                    loadedPage = loaded,
                    errorMessage = chapter?.bufferState?.errors?.get(entry.pageNumber),
                    preservedAspectRatio = chapter?.pageAspectRatios?.get(entry.pageNumber),
                    cropPercent = uiState.preferences.cropPercent,
                    colorFilter = colorFilter,
                    autoTrim = uiState.pageTrim(entry.chapterId, entry.pageNumber, loaded?.bitmap),
                    onRetry = { onRetryPage(entry.chapterId, entry.pageNumber) },
                    canvasBackground = canvas,
                )
            }
        }
    }
}

@Composable
internal fun StripReaderListings(
    uiState: ReaderUiState,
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
    colors: RavenExtendedColors,
    canvas: Color,
) {
    val stripGapDp = uiState.preferences.stripPageGapDp.coerceIn(0, 24).dp
    val dividerColors = remember(colors, canvas) { colors.copy(canvas = canvas) }
    LazyColumn(
        state = listState,
        userScrollEnabled = !isZoomed,
        verticalArrangement = Arrangement.spacedBy(stripGapDp),
        modifier = Modifier
            .fillMaxSize()
            // Slow constant auto-scroll runs without touch boost; at the default ARR category
            // (often 60Hz) 20-300dp/s visibly steps. Votes only on frames where pages move.
            .ravenMotionFrameRate(active = stripAutoScrollEnabled, withLayer = false)
            .graphicsLayer {
                scaleX = transform.zoom
                scaleY = transform.zoom
                translationX = transform.pan.x
                translationY = transform.pan.y
            },
    ) {
        stripReaderPages(uiState, onRetryPage, stripEntries, appendedChapterMap, colorFilter, dividerColors, canvas)
        stripChapterFooter(uiState, onRetryAppendChapter, nextChapter, dividerColors)
    }
}
