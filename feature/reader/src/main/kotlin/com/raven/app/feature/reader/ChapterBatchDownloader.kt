package com.raven.app.feature.reader

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.MediaItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Chapter-granular batch download actions for the serial-comic chapter picker. */
internal class ChapterBatchDownloader(
    private val scope: CoroutineScope,
    private val dispatchers: AppDispatchers,
    private val downloads: GalleryDownloadGateway,
    private val state: () -> GalleryDetailUiState,
    private val snackbar: (String) -> Unit,
) {
    fun downloadChapter(chapter: MediaItem) {
        val title = state().detail?.item?.title.orEmpty()
        scope.launch(dispatchers.io) {
            runCatching { downloads.enqueueGallery(chapter, groupName = title) }
                .onSuccess { snackbar("已加入离线下载：${chapter.title}") }
                .onFailure { snackbar(it.message?.takeIf(String::isNotBlank) ?: "加入下载失败") }
        }
    }

    fun downloadNextChapters() {
        val detail = state().detail ?: return
        val list = state().chapters
        if (list.isEmpty()) {
            snackbar("章节列表尚未加载")
            return
        }
        val current = list.firstOrNull {
            isMatchingSerialChapter(
                it, detail.item.id, detail.item.extra["chapterUrl"].orEmpty(),
                listOfNotNull(detail.item.extra["chapterId"], detail.item.extra["chapterUuid"], detail.item.extra["chapterHid"]),
            )
        } ?: detail.item
        val targets = selectChapterBatch(list, current.id, MAX_CHAPTER_BATCH)
        if (targets.isEmpty()) {
            snackbar("没有可下载的后续章节")
            return
        }
        scope.launch(dispatchers.io) {
            var added = 0
            for (chapter in targets) {
                runCatching { downloads.enqueueGallery(chapter, groupName = detail.item.title) }
                    .onSuccess { added++ }
                    .onFailure { RavenLog.w("GalleryChapter", "Batch chapter download failed", it) }
            }
            snackbar(if (added > 0) "已加入 $added 话离线下载" else "加入下载失败")
        }
    }

    companion object {
        const val MAX_CHAPTER_BATCH: Int = 5
    }
}

/** Convenience for callers that only need the chapter title group. */
internal fun GalleryDetail.groupTitle(): String = item.title
