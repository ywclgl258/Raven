package com.raven.app.feature.player

import com.raven.app.core.common.WorkTagSnapshot
import com.raven.app.core.model.FavoriteItem
import com.raven.app.core.model.FavoriteKind
import com.raven.app.core.model.LikedMedia
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.Shelf
import com.raven.app.core.model.ShelfItem
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.model.VideoStream
import kotlinx.coroutines.launch

internal fun PlayerLibraryCoordinator.toggleWatchLater() {
    val item = session.currentMediaItem() ?: return
    val label = session.localState.value.ui.watchLaterLabel
    session.scope.launch {
        val added = shelves.toggleItem(
            shelfId = Shelf.WATCH_LATER_ID,
            item = ShelfItem(
                shelfId = Shelf.WATCH_LATER_ID,
                siteId = item.siteId,
                mediaId = item.id,
                url = item.url,
                kind = MediaKind.VIDEO,
                title = item.title,
                coverUrl = item.coverUrl,
                durationSeconds = item.durationSeconds,
                addedAt = session.clockMs(),
            ),
        )
        session.sideEffects.tryEmit(
            PlayerSideEffect.ShowMessage(if (added) "已加入$label" else "已移出$label"),
        )
    }
}

internal fun PlayerLibraryCoordinator.setShelfMembership(shelfId: String, add: Boolean) {
    val item = session.currentMediaItem() ?: return
    session.scope.launch(session.dispatchers.io) {
        if (add) {
            shelves.addItem(
                shelfId = shelfId,
                item = ShelfItem(
                    shelfId = shelfId,
                    siteId = item.siteId,
                    mediaId = item.id,
                    url = item.url,
                    kind = MediaKind.VIDEO,
                    title = item.title,
                    coverUrl = item.coverUrl,
                    durationSeconds = item.durationSeconds,
                    addedAt = session.clockMs(),
                ),
            )
        } else {
            shelves.removeItem(shelfId, item.siteId, item.id)
        }
    }
}

internal fun PlayerLibraryCoordinator.createShelfAndAdd(name: String) {
    val trimmed = name.trim()
    val item = session.currentMediaItem() ?: return
    if (trimmed.isEmpty()) return
    session.scope.launch(session.dispatchers.io) {
        val created = shelves.createShelf(name = trimmed)
        shelves.addItem(
            shelfId = created.id,
            item = ShelfItem(
                shelfId = created.id,
                siteId = item.siteId,
                mediaId = item.id,
                url = item.url,
                kind = MediaKind.VIDEO,
                title = item.title,
                coverUrl = item.coverUrl,
                durationSeconds = item.durationSeconds,
                addedAt = session.clockMs(),
            ),
        )
        session.sideEffects.tryEmit(PlayerSideEffect.ShowMessage("已加入片单「${created.name}」"))
    }
}

internal fun PlayerLibraryCoordinator.toggleFavorite() {
    val item = session.currentMediaItem() ?: return
    val detail = session.localState.value.ui.detail
    val extra = WorkTagSnapshot.merge(
        tags = collectPlayerWorkTags(detail, item),
        authors = WorkTagSnapshot.authorTags(detail?.authors.orEmpty(), item.author),
    )
    session.scope.launch {
        val added = favorites.toggle(
            FavoriteItem(
                siteId = item.siteId,
                targetId = item.id,
                kind = FavoriteKind.VIDEO,
                title = item.title,
                url = item.url,
                coverUrl = item.coverUrl,
                addedAt = session.clockMs(),
                extra = extra,
            ),
        )
        session.sideEffects.tryEmit(
            PlayerSideEffect.ShowMessage(if (added) "已收藏视频" else "已取消收藏"),
        )
    }
}

internal fun PlayerLibraryCoordinator.enqueueDownload(stream: VideoStream? = null, groupName: String = "") {
    val item = session.currentMediaItem() ?: return
    if (item.siteId.isLocal) {
        session.sideEffects.tryEmit(PlayerSideEffect.ShowMessage("本地视频已在设备中"))
        return
    }
    val detail = session.localState.value.ui.detail
    val taggedItem = item.copy(tags = collectPlayerWorkTags(detail, item))
    val authors = detail?.authors.orEmpty().ifEmpty { listOfNotNull(item.author) }
    val description = detail?.description.orEmpty()
    session.scope.launch {
        runCatching {
            val chosen = stream ?: preferredPlayerVideoDownloadOption(taggedItem, session, playback)
            if (chosen != null) {
                offline.enqueueVideo(taggedItem, chosen, groupName = groupName.trim(), authors = authors, description = description)
            } else {
                offline.enqueueVideoWithPreferredQuality(taggedItem, groupName = groupName.trim(), authors = authors, description = description)
            }
        }.onSuccess {
            session.sideEffects.tryEmit(PlayerSideEffect.ShowMessage("已加入下载队列"))
        }.onFailure { error ->
            session.sideEffects.tryEmit(
                PlayerSideEffect.ShowMessage(error.message ?: "无法加入下载队列"),
            )
        }
    }
}

internal fun PlayerLibraryCoordinator.toggleLike() {
    val repo = likes ?: return
    val target = session.activeTarget.value ?: return
    val detail = session.localState.value.ui.detail
    val item = detail?.item
    val title = item?.title?.takeIf { it.isNotBlank() } ?: target.title.ifBlank { target.mediaId }
    val url = item?.url?.takeIf { it.isNotBlank() } ?: target.url
    val cover = item?.coverUrl?.takeIf { it.isNotBlank() } ?: target.coverUrl
    val authorName = (detail?.authors?.firstOrNull() ?: item?.author)?.name.orEmpty()
    val allTags = collectPlayerWorkTags(detail, item)

    session.scope.launch {
        if (preferences.currentSettings().isIncognitoForSite(target.siteId) ||
            preferences.privacy.isIncognitoForSite(target.siteId)
        ) {
            session.sideEffects.tryEmit(PlayerSideEffect.ShowMessage("无痕模式下不记录点赞"))
            return@launch
        }
        val liked = repo.toggle(
            LikedMedia(
                siteId = target.siteId,
                mediaId = target.mediaId,
                kind = MediaKind.VIDEO,
                title = title,
                url = url,
                coverUrl = cover,
                authorName = authorName,
                tags = allTags,
                likedAt = session.clockMs(),
            ),
        )
        session.sideEffects.tryEmit(
            PlayerSideEffect.ShowMessage(
                if (liked) {
                    if (allTags.isNotEmpty()) "已点赞 · 已记录 ${allTags.size} 个标签偏好" else "已点赞"
                } else {
                    "已取消点赞"
                },
            ),
        )
    }
}

private fun collectPlayerWorkTags(detail: VideoDetail?, item: MediaItem?): List<TagRef> = buildList {
    detail?.tags?.let(::addAll)
    detail?.characters?.let(::addAll)
    detail?.categories?.let(::addAll)
    detail?.item?.tags?.let(::addAll)
    item?.tags?.let(::addAll)
}.let(WorkTagSnapshot::distinctByIdentity)

internal fun PlayerLibraryCoordinator.toggleTagSubscription(tag: TagRef) = tagActions.toggleSubscription(tag)

internal fun PlayerLibraryCoordinator.toggleTagFavorite(tag: TagRef) = tagActions.toggleFavorite(tag)

internal fun PlayerLibraryCoordinator.saveCustomTagTranslation(tag: TagRef, chineseName: String) =
    tagActions.saveCustomTranslation(tag, chineseName)

internal fun PlayerLibraryCoordinator.cacheDetailTags(siteId: SiteId, mediaId: String, detail: VideoDetail) {
    val repo = mediaTagCache ?: return
    if (siteId.isLocal || mediaId.isBlank()) return
    if (session.latestAppSettings.value.isIncognitoForSite(siteId) ||
        preferences.privacy.isIncognitoForSite(siteId)
    ) {
        return
    }
    val allTags = detail.tags + detail.characters + detail.categories + detail.item.tags
    if (allTags.isEmpty()) return
    session.scope.launch(session.dispatchers.io) {
        val incognito = runCatching { preferences.currentSettings().isIncognitoForSite(siteId) }
            .getOrDefault(false)
        if (!incognito) {
            runCatching { repo.upsertTags(siteId, mediaId, allTags) }
        }
    }
}
