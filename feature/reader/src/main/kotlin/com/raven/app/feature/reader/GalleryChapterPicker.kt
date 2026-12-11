package com.raven.app.feature.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raven.app.core.model.MediaItem

/** 当前选中章节的匹配标识：详情页与阅读器共用同一套提示字段。 */
internal data class ChapterPickerCurrentTarget(
    val currentChapterId: String,
    val currentChapterUrl: String,
    val currentChapterHints: List<String>,
)

@Composable
internal fun GalleryChapterPickerSection(
    chapters: List<MediaItem>,
    loading: Boolean,
    error: String?,
    current: ChapterPickerCurrentTarget,
    onSelect: (MediaItem) -> Unit,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    title: String = "选集",
    fillAvailableHeight: Boolean = false,
    readState: ChapterPickerReadState = ChapterPickerReadState(),
    onLongSelect: ((MediaItem) -> Unit)? = null,
    onOpenNextUnread: ((MediaItem) -> Unit)? = null,
    /** Subtitle suffix for the tap gesture; the detail page reads directly and the reader switches. */
    selectHint: String = "点击切换",
) {
    val ascendingState = rememberSaveable { mutableStateOf(true) }
    var ascending by ascendingState
    val filterState = rememberSaveable { mutableStateOf(ChapterFilter.ALL) }
    var filter by filterState
    val filtered = remember(chapters, filter, readState) {
        filterChapters(chapters, filter, readState)
    }
    val ordered = remember(filtered, ascending) {
        if (ascending) filtered else filtered.asReversed()
    }
    val currentIndex = remember(ordered, current.currentChapterId, current.currentChapterUrl, current.currentChapterHints) {
        ordered.indexOfFirst { chapter ->
            isMatchingSerialChapter(chapter, current.currentChapterId, current.currentChapterUrl, current.currentChapterHints)
        }.coerceAtLeast(0)
    }
    val gridState = rememberLazyGridState(initialFirstVisibleItemIndex = currentIndex)
    // Keep the active chapter in view when switching filters or sort order, not only at first open.
    LaunchedEffect(currentIndex, ordered.size) {
        if (ordered.isNotEmpty()) gridState.scrollToItem(currentIndex)
    }
    val completedCount = chapters.count { readState.isCompleted(it.id) }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        ChapterPickerHeader(
            chapters, loading, title, readState, onOpenNextUnread, selectHint, completedCount,
            ascendingState, filterState, ordered.size,
        )

        ChapterPickerContent(
            chapters, loading, error, current.currentChapterId, current.currentChapterUrl, current.currentChapterHints,
            onSelect, onRefresh, fillAvailableHeight, readState, onLongSelect, ordered,
            gridState, filter,
        )
    }
}
