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
    /** Called instead of opening a chapter nobody can name; the screen shows the picker notice. */
    private val onAskChapterPick: () -> Unit = {},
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
     * - offline (including an offline-only screen) the download row is keyed by the id the copy was
     *   saved under, so the screen's own item keeps its identity: rebinding would look up a copy that
     *   does not exist, and an unprovable root page opens at its first page instead of seeking;
     * - online a serial root shows one chapter, so the reader is bound to that chapter and the saved
     *   row names it. When the root can be bound, the page comes from that chapter; when neither the
     *   displayed root nor its history can name a chapter, the reader is not opened at all and the
     *   screen asks for a pick, so no page is replayed onto a reordered first chapter.
     */
    fun openReader(page: Int, offline: Boolean) {
        if (offline || uiState.offlineOnly) {
            read(detail.item, safeRootPage(page), offline = true)
            return
        }
        val bound = chapterBoundItem()
        val unboundRoot = isRootOnScreen() && bound.id == detail.item.id
        if (unboundRoot && uiState.resumeNeedsChapterPick) {
            onAskChapterPick()
            return
        }
        // A bound chapter is a proven identity, so the row the reader saves names it; the bare root
        // always starts at page 1 instead of carrying a page that belonged to another chapter.
        read(bound, if (unboundRoot) RavenRoute.Reader.FIRST_PAGE else safeRootPage(page))
    }

    /** True when this screen shows the bare serial work instead of one of its chapters. */
    private fun isRootOnScreen(): Boolean {
        val work = uiState.workSeriesId?.takeIf(String::isNotBlank) ?: return false
        return detail.item.id == work
    }

    /** An unprovable page is never replayed; a proven record keeps the page it saved. */
    private fun safeRootPage(page: Int): Int =
        if (uiState.resumeNeedsChapterPick) RavenRoute.Reader.FIRST_PAGE else page

    /** The chapter entry of the displayed root, proven by the shared stable-hint matcher. */
    private fun chapterBoundItem(): MediaItem {
        val item = detail.item
        if (!item.kind.isSerialComic || item.id != uiState.workSeriesId) return item
        val hints = serialChapterHints(item)
        if (hints.isNotEmpty()) {
            uiState.chapters.firstOrNull { chapter ->
                isMatchingSerialChapter(
                    chapter = chapter,
                    currentChapterId = item.id,
                    currentChapterUrl = item.extra["chapterUrl"].orEmpty(),
                    hints = hints,
                )
            }?.let { return it }
        }
        // Baozimh's displayed chapter is only addressable by a work-scoped slot.
        val slot = item.extra["chapterSlot"]
        return uiState.chapters.firstOrNull { chapter ->
            isMatchingChapterSlot(chapter, uiState.workSeriesId, slot)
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
