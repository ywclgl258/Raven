package com.raven.app.feature.reader

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.MediaItem

internal fun LazyListScope.galleryChaptersItems(
    uiState: GalleryDetailUiState,
    detail: GalleryDetail,
    onRefreshChapters: () -> Unit,
    onOpenChapter: (MediaItem) -> Unit,
    onOpenChapterDetail: (MediaItem) -> Unit,
    onOpenReader: (startPage: Int, offlineOnly: Boolean) -> Unit,
    onDeleteBookmark: (String) -> Unit,
    isSerialComic: Boolean,
    onDownloadChapter: (MediaItem) -> Unit = {},
    onDownloadNextChapters: () -> Unit = {},
) {
    if (uiState.pageBookmarks.isNotEmpty()) {
        item(key = "bookmarks") {
            PageBookmarksSection(
                bookmarks = uiState.pageBookmarks,
                onJumpToPage = { page -> onOpenReader(page, uiState.isLocal) },
                onDeleteBookmark = onDeleteBookmark,
                modifier = Modifier.testTag(ReaderTestTags.GALLERY_DETAIL_BOOKMARKS),
            )
        }
    }

    // 连载漫画：章节选择（替代图页预览）
    if (isSerialComic) {
        item(key = "chapter_picker") {
            GalleryChapterPickerSection(
                chapters = uiState.chapters,
                loading = uiState.chaptersLoading,
                error = uiState.chaptersError,
                current = ChapterPickerCurrentTarget(
                    currentChapterId = detail.item.id,
                    currentChapterUrl = detail.item.extra["chapterUrl"].orEmpty(),
                    currentChapterHints = listOfNotNull(
                        detail.item.extra["chapterId"],
                        detail.item.extra["chapterUuid"],
                        detail.item.extra["chapterHid"],
                    ),
                ),
                onSelect = onOpenChapter,
                onLongSelect = onOpenChapterDetail,
                onRefresh = onRefreshChapters,
                readState = uiState.chapterPickerReadState,
                onOpenNextUnread = onOpenChapter,
                selectHint = "点击直接阅读，长按看单话详情",
            )
        }
        item(key = "chapter_batch_download") {
            com.raven.app.core.designsystem.component.RavenGroupedSection(
                modifier = Modifier.padding(horizontal = 16.dp),
                title = "章节离线",
            ) {
                com.raven.app.core.designsystem.component.RavenGroupedRow(
                    title = "缓存本话",
                    subtitle = "把当前章节加入离线下载队列",
                    icon = com.raven.app.core.designsystem.icon.RavenIcons.Outlined.Download,
                    onClick = { onDownloadChapter(detail.item) },
                )
                com.raven.app.core.designsystem.component.RavenGroupedDivider()
                com.raven.app.core.designsystem.component.RavenGroupedRow(
                    title = "缓存后续 5 话",
                    subtitle = "从下一未读章节开始批量加入下载队列",
                    icon = com.raven.app.core.designsystem.icon.RavenIcons.Outlined.CloudDownload,
                    onClick = onDownloadNextChapters,
                )
            }
        }
    }
}
