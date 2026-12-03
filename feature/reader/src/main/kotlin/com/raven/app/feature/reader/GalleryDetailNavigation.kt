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
) {
    private fun read(item: MediaItem, page: Int, offline: Boolean = false) =
        navigator.openReader(
            siteId = item.siteId,
            mediaId = item.id,
            url = item.url,
            startPage = page,
            offlineOnly = uiState.offlineOnly || offline || item.siteId.isLocal,
            parent = parent,
        )

    fun openReader(page: Int, offline: Boolean) = read(detail.item, page, offline)
    fun openResume(target: GalleryResumeTarget) = read(target.item, target.startPage)
    fun openChapter(chapter: MediaItem) {
        val saved = uiState.readingProgressByMediaId[chapter.id]
        val page = saved?.currentPage?.takeIf { !saved.completed && it > 0 }
            ?: RavenRoute.Reader.UNSPECIFIED_START_PAGE
        read(chapter, page)
    }
    fun openChapterDetail(chapter: MediaItem) = navigator.openGallery(
        siteId = chapter.siteId,
        mediaId = chapter.id,
        url = chapter.url,
        offlineOnly = uiState.offlineOnly,
        parent = parent,
    )
    fun openVideo(item: MediaItem) = navigator.openVideo(item.siteId, item.id, item.url, item.title, item.coverUrl)
    fun openRelated(item: MediaItem) {
        when {
            item.kind.isVideo -> openVideo(item)
            item.kind.isAudio -> navigator.openAudioWork(item.siteId, item.id, item.url, item.title, item.coverUrl)
            else -> navigator.openGallery(item.siteId, item.id, item.url)
        }
    }
    fun openAuthor(author: AuthorRef) = navigator.openAuthorSearch(author, crossSite = true, sourceSiteId = detail.item.siteId)
    fun openTag(tag: TagRef) = navigator.openTagFeed(detail.item.siteId, tag)
    fun findSameWork() = navigator.openWorkSearch(detail.item)
}
