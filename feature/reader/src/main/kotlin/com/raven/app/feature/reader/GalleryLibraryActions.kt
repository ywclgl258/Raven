package com.raven.app.feature.reader

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.WorkTagSnapshot
import com.raven.app.core.database.domain.LikeRecommendationEngine
import com.raven.app.core.database.repository.BookmarkRepository
import com.raven.app.core.database.repository.FavoriteRepository
import com.raven.app.core.database.repository.LikeRepository
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.database.repository.ShelfRepository
import com.raven.app.core.model.FavoriteItem
import com.raven.app.core.model.FeatureTutorialIds
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.LikedMedia
import com.raven.app.core.model.Shelf
import com.raven.app.core.model.ShelfItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Handles gallery actions that write to the user's local library or preferences. */
internal class GalleryLibraryActions(
    private val scope: CoroutineScope,
    private val dispatchers: AppDispatchers,
    private val state: MutableStateFlow<GalleryDetailUiState>,
    private val favorites: FavoriteRepository,
    private val shelves: ShelfRepository,
    private val likes: LikeRepository?,
    private val bookmarks: BookmarkRepository,
    private val preferences: PreferencesRepository,
    private val clock: () -> Long,
    private val snackbar: (String) -> Unit,
) {
    fun toggleFavorite() {
        val detail = state.value.detail ?: return
        val item = detail.item
        val extra = WorkTagSnapshot.merge(
            tags = detail.allWorkTags(),
            authors = WorkTagSnapshot.authorTags(detail.authors, item.author),
        )
        scope.launch(dispatchers.io) {
            val added = favorites.toggle(
                FavoriteItem(
                    siteId = item.siteId,
                    targetId = item.id,
                    kind = favoriteKindOf(item.kind),
                    title = item.title,
                    url = item.url,
                    coverUrl = item.coverUrl,
                    addedAt = clock(),
                    extra = extra,
                ),
            )
            snackbar(if (added) "已加入收藏" else "已取消收藏")
        }
    }

    fun toggleWatchLater() {
        val detail = state.value.detail ?: return
        // 漫画和写真通过阅读进度续读，稍后看只用于视频。
        if (!detail.item.kind.isVideo) return
        scope.launch(dispatchers.io) {
            val shelfId = Shelf.WATCH_LATER_ID
            val added = shelves.toggleItem(shelfId, detail.toShelfItem(shelfId))
            snackbar(if (added) "已加入稍后看" else "已移出稍后看")
        }
    }

    fun toggleLike() {
        val repository = likes ?: return
        val detail = state.value.detail ?: return
        val item = detail.item
        val tags = detail.allWorkTags().distinctBy { LikeRecommendationEngine.scoringTagKey(it) }
        val authorName = (detail.authors.firstOrNull() ?: item.author)?.name.orEmpty()
        scope.launch(dispatchers.io) {
            if (preferences.currentSettings().isIncognitoForSite(item.siteId) ||
                preferences.privacy.isIncognitoForSite(item.siteId)
            ) {
                snackbar("无痕模式下不记录点赞")
                return@launch
            }
            val liked = repository.toggle(
                LikedMedia(
                    siteId = item.siteId,
                    mediaId = item.id,
                    kind = item.kind,
                    title = item.title,
                    url = item.url,
                    coverUrl = item.coverUrl,
                    authorName = authorName,
                    tags = tags,
                    likedAt = clock(),
                ),
            )
            snackbar(
                when {
                    !liked -> "已取消点赞"
                    tags.isEmpty() -> "已点赞"
                    else -> "已点赞 · 已记录 ${tags.size} 个标签偏好"
                },
            )
        }
    }

    fun completeDetailTutorial() {
        state.update { it.copy(showDetailTutorial = false) }
        scope.launch(dispatchers.io) { preferences.tutorials.markTutorialSeen(FeatureTutorialIds.DETAIL_ACTIONS) }
    }

    fun skipAllTutorials() {
        state.update { it.copy(showDetailTutorial = false) }
        scope.launch(dispatchers.io) { preferences.tutorials.markTutorialsSeen(FeatureTutorialIds.ALL) }
    }

    fun openShelfPicker() {
        state.update { if (it.detail == null) it else it.copy(showShelfPicker = true) }
    }

    fun dismissShelfPicker() {
        state.update { it.copy(showShelfPicker = false) }
    }

    fun setShelfMembership(shelfId: String, add: Boolean) {
        val detail = state.value.detail ?: return
        scope.launch(dispatchers.io) {
            readerResult {
                if (add) {
                    shelves.addItem(shelfId, detail.toShelfItem(shelfId))
                } else {
                    shelves.removeItem(shelfId, detail.item.siteId, detail.item.id)
                }
            }.onFailure { error -> snackbar(error.message?.takeIf(String::isNotBlank) ?: "更新片单失败") }
        }
    }

    fun createShelfAndAdd(name: String) {
        val clean = name.trim()
        if (clean.isEmpty()) return
        val detail = state.value.detail ?: return
        scope.launch(dispatchers.io) {
            readerResult {
                val created = shelves.createShelf(name = clean)
                shelves.addItem(created.id, detail.toShelfItem(created.id))
                created
            }.onSuccess { created ->
                snackbar("已加入片单「${created.name}」")
            }.onFailure { error -> snackbar(error.message?.takeIf(String::isNotBlank) ?: "创建片单失败") }
        }
    }

    fun deleteBookmark(bookmarkId: String) {
        scope.launch(dispatchers.io) {
            bookmarks.deletePageBookmark(bookmarkId)
            snackbar("已删除页码书签")
        }
    }

    private fun GalleryDetail.toShelfItem(shelfId: String) = ShelfItem(
        shelfId = shelfId,
        siteId = item.siteId,
        mediaId = item.id,
        url = item.url,
        kind = item.kind,
        title = item.title,
        coverUrl = item.coverUrl,
        addedAt = clock(),
        pageCount = pageCount,
    )
}
