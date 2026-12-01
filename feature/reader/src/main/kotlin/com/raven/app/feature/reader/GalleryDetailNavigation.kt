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
    private fun read(item: MediaItem, page: Int, offline: Boolean) =
        navigator.openReader(item.siteId, item.id, item.url, page, offline, null, parent)
    fun openReader(page: Int, offline: Boolean) = read(detail.item, page, offline)
    fun openResume(target: GalleryResumeTarget) = read(target.item, target.startPage, target.item.siteId.isLocal)
    fun openChapter(chapter: MediaItem) {
        val saved = uiState.readingProgressByMediaId[chapter.id]
        val page = saved?.currentPage?.takeIf { !saved.completed && it > 0 } ?: 1
        read(chapter, page, chapter.siteId.isLocal)
    }
    fun openChapterDetail(chapter: MediaItem) = navigator.openGallery(chapter.siteId, chapter.id, chapter.url, parent = parent)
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
