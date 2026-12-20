package com.raven.app.feature.reader

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Streams reading history for the active site into the reader UI state so the chapter sheet can
 * show read markers and a next-unread target, matching the serial gallery detail.
 */
internal class ReaderChapterReadState(
    private val scope: CoroutineScope,
    private val siteId: SiteId,
    private val isInvalidSiteId: Boolean,
    private val historyRepository: HistoryRepository,
    private val update: ((ReaderUiState) -> ReaderUiState) -> Unit,
) {
    fun observe() {
        if (isInvalidSiteId) return
        scope.launch {
            historyRepository.observeReadingProgressBySite(siteId).collect { rows ->
                val map = rows.associateBy { it.mediaId }
                update { it.copy(readingProgressByMediaId = map) }
            }
        }
    }
}

/**
 * Selects the chapters to enqueue for "download next N": everything strictly after the current
 * chapter, capped at [limit]. Unknown current chapters fall back to the list start.
 */
internal fun selectChapterBatch(
    chapters: List<MediaItem>,
    currentChapterId: String,
    limit: Int = 5,
): List<MediaItem> {
    if (chapters.isEmpty() || limit <= 0) return emptyList()
    val index = chapters.indexOfFirst { it.id == currentChapterId }
    val start = if (index >= 0) index + 1 else 0
    return chapters.drop(start).take(limit)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReaderChaptersSheet(
    uiState: ReaderUiState,
    onSelectChapter: (MediaItem) -> Unit,
    onRefresh: () -> Unit,
    onOpenDetail: () -> Unit,
    onDismiss: () -> Unit,
) {
    val current = uiState.chapterTarget() ?: return
    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = "选话",
        subtitle = uiState.displayTitle,
        trailingAction = { RavenTextButton(text = "作品详情", onClick = onOpenDetail) },
        contentPadding = PaddingValues(0.dp),
        modifier = Modifier.testTag(ReaderTestTags.READER_CHAPTERS_SHEET),
    ) {
        GalleryChapterPickerSection(
            chapters = uiState.chapters,
            loading = uiState.isChapterListLoading,
            error = uiState.chapterListError,
            current = current,
            onSelect = onSelectChapter,
            onRefresh = onRefresh,
            title = "章节列表",
            fillAvailableHeight = true,
            readState = uiState.chapterPickerReadState,
            modifier = Modifier.fillMaxWidth().fillMaxHeight(0.9f),
        )
    }
}
