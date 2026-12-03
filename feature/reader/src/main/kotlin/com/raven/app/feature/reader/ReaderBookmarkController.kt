package com.raven.app.feature.reader

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.database.repository.BookmarkRepository
import com.raven.app.core.database.repository.ImageFavoriteLimitReachedException
import com.raven.app.core.model.ImageFavorite
import com.raven.app.core.model.PageBookmark
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Page bookmarks, single-image favorites and their reactive persistence for [ReaderViewModel].
 *
 * Page-scoped actions resolve the chapter that currently owns the viewport, so continuous STRIP
 * reading into an appended serial chapter records the correct mediaId/pages instead of the
 * initially opened chapter. Extracted from [ReaderViewModel]; the ViewModel keeps thin delegates.
 */
internal class ReaderBookmarkController(
    private val scope: CoroutineScope,
    private val dispatchers: AppDispatchers,
    private val repository: BookmarkRepository,
    private val siteId: SiteId,
    private val mediaId: String,
    private val isInvalidSiteId: Boolean,
    private val uiState: StateFlow<ReaderUiState>,
    private val update: ((ReaderUiState) -> ReaderUiState) -> Unit,
    private val clock: () -> Long,
    private val notice: (String) -> Unit,
) {
    fun observe() {
        if (isInvalidSiteId) return
        val primaryBookmarks = repository.observePageBookmarks(siteId, mediaId)
            .shareIn(scope, SharingStarted.WhileSubscribed(), replay = 1)
        scope.launch(dispatchers.main) {
            primaryBookmarks.collectLatest { bookmarks ->
                update { it.copy(thumbnailPageBookmarks = bookmarks) }
            }
        }
        scope.launch(dispatchers.main) {
            uiState.map { it.displayMediaId }.distinctUntilChanged().collectLatest { id ->
                combine(
                    if (id == mediaId) primaryBookmarks else repository.observePageBookmarks(siteId, id),
                    repository.observeImageFavoritesForMedia(siteId, id),
                ) { bookmarks, imageFavorites ->
                    Pair(bookmarks, imageFavorites.mapTo(linkedSetOf()) { it.pageIndex })
                }.collectLatest { (bookmarks, imageFavoritePages) ->
                    update { current ->
                        if (current.displayMediaId != id) {
                            current
                        } else {
                            current.copy(
                                pageBookmarks = bookmarks,
                                imageFavoritePages = imageFavoritePages,
                            )
                        }
                    }
                }
            }
        }
    }
    fun toggleCurrentPageBookmark(note: String = "") {
        val snapshot = uiState.value
        val detail = snapshot.detail ?: return
        val context = resolveActivePageContext(snapshot, detail, mediaId)
        scope.launch(dispatchers.io) {
            val added = repository.togglePageBookmark(
                PageBookmark(
                    id = "",
                    siteId = siteId,
                    mediaId = context.mediaId,
                    url = context.url,
                    title = context.title,
                    coverUrl = context.coverUrl,
                    page = context.page,
                    totalPages = context.totalPages,
                    scrollOffsetPx = if (context.mediaId == mediaId) {
                        snapshot.stripScrollOffsetPx
                    } else {
                        snapshot.activeStripChapterOffsetPx
                    },
                    note = note.trim(),
                    createdAt = clock(),
                ),
            )
            notice(if (added) "已添加第 ${context.page} 页书签" else "已取消第 ${context.page} 页书签")
        }
    }

    fun deletePageBookmark(bookmarkId: String) {
        scope.launch(dispatchers.io) {
            repository.deletePageBookmark(bookmarkId)
            notice("已删除书签")
        }
    }

    fun toggleCurrentPageImageFavorite(onChanged: ((Boolean) -> Unit)? = null) {
        val snapshot = uiState.value
        val detail = snapshot.detail ?: return
        val context = resolveActivePageContext(snapshot, detail, mediaId)
        val page = context.page
        val loadedPage = context.bufferState.pages[page]?.page
        val detailPage = context.detail.pages.firstOrNull { it.index == page }
        val pageUrl = loadedPage?.pageUrl?.takeIf(String::isNotBlank)
            ?: detailPage?.pageUrl?.takeIf(String::isNotBlank)
            ?: context.url
        val imageUrl = loadedPage?.imageUrl?.takeIf(String::isNotBlank)
            ?: detailPage?.imageUrl?.takeIf(String::isNotBlank)
            ?: detailPage?.thumbUrl?.takeIf(String::isNotBlank)
            ?: context.coverUrl

        scope.launch(dispatchers.io) {
            try {
                val added = repository.toggleImageFavorite(
                    ImageFavorite(
                        id = "",
                        siteId = siteId,
                        mediaId = context.mediaId,
                        mediaTitle = context.title,
                        pageUrl = pageUrl,
                        imageUrl = imageUrl,
                        pageIndex = page,
                        addedAt = clock(),
                    ),
                )
                notice(if (added) "已收藏第 $page 页单图" else "已取消收藏第 $page 页单图")
                if (onChanged != null) withContext(dispatchers.main) {
                    val current = uiState.value
                    if (current.displayMediaId == context.mediaId && current.displayCurrentPage == page) onChanged(added)
                }
            } catch (error: ImageFavoriteLimitReachedException) {
                notice("单图收藏已达 ${error.limit} 张上限，请先取消收藏一张。")
            }
        }
    }
}
