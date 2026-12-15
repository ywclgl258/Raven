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

    /**
     * Online reading and offline reading answer different questions:
     * - online, a serial work root shows one chapter, so the reader is bound to that chapter so the
     *   saved page names its chapter; when the chapter cannot be proven yet (catalogue still
     *   loading, failed, single root without chaptersUrl, non-chapter ids) the root stays and an
     *   explicit page 1 stops the reader from implicitly resuming an old root page;
     * - offline, the download row is keyed by the id the copy was saved under, so the root keeps its
     *   own identity and its own page. Rebinding to another chapter would look up a missing copy.
     */
    fun openReader(page: Int, offline: Boolean): Unit = if (offline) {
        read(detail.item, page, offline = true)
    } else {
        val bound = chapterBoundItem()
        val safePage = if (bound.id == detail.item.id && uiState.resumeNeedsChapterPick) {
            RavenRoute.Reader.FIRST_PAGE
        } else {
            page
        }
        read(bound, safePage)
    }

    /** The chapter entry of the displayed root, proven by the shared stable-hint matcher. */
    private fun chapterBoundItem(): MediaItem {
        val item = detail.item
        if (!item.kind.isSerialComic || item.id != uiState.workSeriesId) return item
        val hints = serialChapterHints(item)
        if (hints.isEmpty()) return item
        return uiState.chapters.firstOrNull { chapter ->
            isMatchingSerialChapter(
                chapter = chapter,
                currentChapterId = item.id,
                currentChapterUrl = item.extra["chapterUrl"].orEmpty(),
                hints = hints,
            )
        } ?: item
    }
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
    fun openVideo(item: MediaItem) {
        if (!item.kind.isVideo || item.id.isBlank() || item.url.isBlank()) return
        navigator.openVideo(item.siteId, item.id, item.url, item.title, item.coverUrl)
    }
    fun openRelated(item: MediaItem) {
        when {
            item.kind.isVideo -> openVideo(item)
            item.kind.isAudio -> navigator.openAudioWork(item.siteId, item.id, item.url, item.title, item.coverUrl)
            else -> navigator.openGallery(item.siteId, item.id, item.url)
        }
    }
    // 作者点击必须走站点内作者筛选（SiteFeed scope=AUTHOR）：关键词搜索会把同名的其他作者作品一起返回。
    fun openAuthor(author: AuthorRef) = navigator.openAuthorFeed(detail.item.siteId, author)
    fun openTag(tag: TagRef) = navigator.openTagFeed(detail.item.siteId, tag)
    fun findSameWork() = navigator.openWorkSearch(detail.item)
}
