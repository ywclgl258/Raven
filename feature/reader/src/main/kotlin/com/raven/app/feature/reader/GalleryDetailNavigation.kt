package com.raven.app.feature.reader

import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.TagRef

internal class GalleryDetailNavigation(
    private val navigator: ReaderNavigator,
    private val uiState: GalleryDetailUiState,
    private val detail: GalleryDetail,
    private val parent: RavenRoute.ReaderParent?,
    private val onAskChapterPick: () -> Unit = {},
) {
    private fun read(item: MediaItem, page: Int, offline: Boolean = false) {
        if (!offline && !uiState.offlineOnly && item.chapterRestriction != null) {
            openChapterDetail(item)
            return
        }
        val downloaded = uiState.downloadedPages
        val targetPage = if (uiState.offlineOnly && downloaded.isNotEmpty() && page !in downloaded) {
            downloaded.first()
        } else {
            page
        }
        navigator.openReader(
            siteId = item.siteId,
            mediaId = item.id,
            url = item.url,
            startPage = targetPage,
            offlineOnly = uiState.offlineOnly || offline || item.siteId.isLocal,
            parent = parent,
        )
    }

    /** A preview or bookmark explicitly identifies a page of the displayed copy. */
    fun openReader(page: Int, offline: Boolean) {
        val item = detail.item
        val copy = offline || uiState.offlineOnly
        val bound = if (!copy && item.id == uiState.workSeriesId) {
            uiState.chapters.boundSerialChapter(item, uiState.workSeriesId)
        } else null
        read(bound ?: item, page, copy)
    }

    fun openPrimary() {
        val target = uiState.resumeTarget
        when {
            target != null -> read(target.item, target.startPage)
            uiState.resumeNeedsChapterPick ||
                (detail.pageCount <= 0 && detail.pages.isEmpty() && !detail.chaptersUrl.isNullOrBlank()) -> onAskChapterPick()
            else -> openReader(uiState.offlineOpenPage, uiState.isLocal)
        }
    }

    fun openChapter(chapter: MediaItem) {
        val page = uiState.chapterResumePage(chapter) ?: RavenRoute.Reader.UNSPECIFIED_START_PAGE
        read(chapter, page)
    }
    fun openChapterDetail(chapter: MediaItem) = navigator.openGallery(
        siteId = chapter.siteId,
        mediaId = chapter.id,
        url = chapter.url,
        offlineOnly = uiState.offlineOnly,
        queueToken = null,
        parent = parent,
        title = chapter.title,
        coverUrl = chapter.coverUrl.ifBlank { detail.item.coverUrl },
    )
    fun openVideo(item: MediaItem) {
        if (!item.kind.isVideo || item.id.isBlank() || item.url.isBlank()) return
        navigator.openVideo(item.siteId, item.id, item.url, item.title, item.coverUrl)
    }
    fun openRelated(item: MediaItem) {
        when {
            item.kind.isVideo -> openVideo(item)
            item.kind.isAudio -> navigator.openAudioWork(item.siteId, item.id, item.url, item.title, item.coverUrl)
            else -> navigator.openGallery(
                siteId = item.siteId,
                mediaId = item.id,
                url = item.url,
                offlineOnly = false,
                queueToken = null,
                parent = null,
                title = item.title,
                coverUrl = item.coverUrl,
            )
        }
    }
    // 作者点击必须走站点内作者筛选（SiteFeed scope=AUTHOR）：关键词搜索会把同名的其他作者作品一起返回。
    fun openAuthor(author: AuthorRef) = navigator.openAuthorFeed(detail.item.siteId, author)
    fun openTag(tag: TagRef) = navigator.openTagFeed(detail.item.siteId, tag)
    fun findSameWork() = navigator.openWorkSearch(detail.item)
}
