package com.raven.app.feature.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenCircularProgress
import com.raven.app.core.designsystem.component.RavenEmptyState
import com.raven.app.core.designsystem.component.RavenErrorState
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.MediaItem

@Composable
internal fun ColumnScope.ChapterPickerGrid(
    currentChapterId: String,
    currentChapterUrl: String,
    currentChapterHints: List<String>,
    onSelect: (MediaItem) -> Unit,
    fillAvailableHeight: Boolean,
    readState: ChapterPickerReadState,
    onLongSelect: ((MediaItem) -> Unit)?,
    ordered: List<MediaItem>,
    gridState: LazyGridState,
) {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 96.dp),
        state = gridState,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .then(
                if (fillAvailableHeight) {
                    Modifier.weight(1f)
                } else {
                    Modifier.heightIn(max = 520.dp)
                },
            ),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        gridItems(ordered, key = { it.id }) { chapter ->
            val selected = isMatchingSerialChapter(
                chapter = chapter,
                currentChapterId = currentChapterId,
                currentChapterUrl = currentChapterUrl,
                hints = currentChapterHints,
            )
            GalleryChapterTile(
                title = chapter.title,
                selected = selected,
                progress = readState.progressByMediaId[chapter.id],
                onClick = { onSelect(chapter) },
                onLongClick = onLongSelect?.let { open -> { open(chapter) } },
            )
        }
    }
}

@Composable
internal fun ColumnScope.ChapterPickerContent(
    chapters: List<MediaItem>,
    loading: Boolean,
    error: String?,
    currentChapterId: String,
    currentChapterUrl: String,
    currentChapterHints: List<String>,
    onSelect: (MediaItem) -> Unit,
    onRefresh: () -> Unit,
    fillAvailableHeight: Boolean,
    readState: ChapterPickerReadState,
    onLongSelect: ((MediaItem) -> Unit)?,
    ordered: List<MediaItem>,
    gridState: LazyGridState,
) {
    val colors = LocalRavenColors.current
    when {
        loading && chapters.isEmpty() -> Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 180.dp),
            contentAlignment = Alignment.Center,
        ) {
            RavenCircularProgress(color = colors.crimson)
        }
        !error.isNullOrBlank() && chapters.isEmpty() -> RavenErrorState(
            message = error.orEmpty(),
            onRetry = onRefresh,
            modifier = Modifier.fillMaxWidth(),
        )
        chapters.isEmpty() -> RavenEmptyState(
            title = "暂无章节",
            message = "该作品暂未提供可阅读章节，可刷新目录后重试。",
            modifier = Modifier.fillMaxWidth(),
        )
        else -> ChapterPickerGrid(
            currentChapterId, currentChapterUrl, currentChapterHints, onSelect,
            fillAvailableHeight, readState, onLongSelect, ordered, gridState,
        )
    }
}
