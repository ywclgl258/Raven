package com.raven.app.feature.reader

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.model.MediaItem

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReaderChaptersSheet(
    uiState: ReaderUiState,
    onSelectChapter: (MediaItem) -> Unit,
    onRefresh: () -> Unit,
    onOpenDetail: () -> Unit,
    onDismiss: () -> Unit,
) {
    val detail = uiState.detail ?: return
    val activeChapter = uiState.activeStripChapter
    // Use strictly the active chapter's identity (appended or primary) so only one chapter highlights.
    val currentChapterUrl = activeChapter?.url ?: detail.item.extra["chapterUrl"].orEmpty()
    val currentChapterHints = remember(activeChapter, detail.item, uiState.mediaId, uiState.displayMediaId) {
        if (activeChapter != null) {
            listOfNotNull(
                activeChapter.mediaId,
                activeChapter.detail.item.id,
                activeChapter.detail.item.extra["chapterId"],
                activeChapter.detail.item.extra["chapterUuid"],
                activeChapter.detail.item.extra["chapterHid"],
            )
        } else {
            listOfNotNull(
                uiState.mediaId,
                detail.item.id,
                detail.item.extra["chapterId"],
                detail.item.extra["chapterUuid"],
                detail.item.extra["chapterHid"],
            )
        }
    }

    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = "选话",
        subtitle = uiState.displayTitle,
        contentPadding = PaddingValues(0.dp),
        modifier = Modifier.testTag(ReaderTestTags.READER_CHAPTERS_SHEET),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.85f),
        ) {
            GalleryChapterPickerSection(
                chapters = uiState.chapters,
                loading = uiState.isChapterListLoading,
                error = uiState.chapterListError,
                currentChapterId = uiState.displayMediaId,
                currentChapterUrl = currentChapterUrl,
                currentChapterHints = currentChapterHints,
                onSelect = onSelectChapter,
                onRefresh = onRefresh,
                title = "章节列表",
                fillAvailableHeight = true,
                readState = uiState.chapterPickerReadState,
                modifier = Modifier.weight(1f),
            )
            RavenGroupedSection(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                RavenGroupedRow(
                    title = "返回作品详情",
                    subtitle = "查看作品简介、收藏与下载",
                    icon = RavenIcons.Outlined.Info,
                    showChevron = true,
                    onClick = onOpenDetail,
                )
            }
        }
    }
}
