package com.raven.app.feature.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenFilterChip
import com.raven.app.core.designsystem.component.RavenTextField
import com.raven.app.core.designsystem.component.RavenTextFieldOptions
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
            chapters, loading, title, readState, onOpenNextUnread, completedCount,
            ascendingState, filterState, ordered.size,
        )
        if (chapters.size > 24) ChapterPositionControls(chapters, readState, onSelect)

        ChapterPickerContent(
            chapters, loading, error, current.currentChapterId, current.currentChapterUrl, current.currentChapterHints,
            onSelect, onRefresh, fillAvailableHeight, readState, onLongSelect, ordered,
            gridState, filter,
        )
    }
}

/** Use source order for positions. Titles can repeat, and filters may hide the requested chapter. */
@Composable
private fun ChapterPositionControls(
    chapters: List<MediaItem>,
    readState: ChapterPickerReadState,
    onSelect: (MediaItem) -> Unit,
) {
    val last = remember(chapters, readState.progressByMediaId) {
        chapters.mapNotNull { chapter ->
            readState.progressByMediaId[chapter.id]?.takeIf { it.siteId == chapter.siteId }?.let { chapter to it.updatedAt }
        }.maxByOrNull { it.second }?.first
    }
    var position by rememberSaveable(chapters.first().id) { mutableStateOf("") }
    val target = position.toIntOrNull()?.let { chapters.getOrNull(it - 1) }
    val jump = { target?.let(onSelect) ?: Unit }
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        RavenTextField(
            value = position,
            onValueChange = { value -> if (value.all(Char::isDigit)) position = value },
            modifier = Modifier.weight(1f).testTag("chapter_position"),
            options = RavenTextFieldOptions(
                label = { Text("目录序号") },
                placeholder = { Text("1–${chapters.size}") },
                singleLine = true,
                isError = position.isNotEmpty() && target == null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { jump() }),
            ),
        )
        RavenFilterChip("跳到章号", false, jump, Modifier.testTag("chapter_jump"), enabled = target != null)
        if (last != null) {
            RavenFilterChip("上次读到", false, { onSelect(last) }, Modifier.testTag("chapter_last_read"))
        }
    }
}
