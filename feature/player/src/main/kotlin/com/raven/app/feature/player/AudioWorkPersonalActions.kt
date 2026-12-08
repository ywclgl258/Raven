package com.raven.app.feature.player

import androidx.lifecycle.viewModelScope
import com.raven.app.core.model.FavoriteItem
import com.raven.app.core.model.FavoriteKind
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.ShelfItem
import kotlinx.coroutines.launch

fun AudioWorkViewModel.toggleFavorite() {
    val repo = favoriteRepository ?: return
    val item = resolveAudioMediaItem(contentState.value.detail?.item, siteId, route)
    viewModelScope.launch {
        val added = repo.toggle(
            FavoriteItem(
                siteId = siteId,
                targetId = route.mediaId,
                kind = FavoriteKind.AUDIO,
                title = item.title,
                url = item.url.ifBlank { route.url },
                coverUrl = item.coverUrl.ifBlank { route.coverUrl },
                addedAt = clockMs(),
            ),
        )
        _messages.tryEmit(if (added) "已收藏音声作品" else "已取消收藏")
    }
}

fun AudioWorkViewModel.setShelfMembership(shelfId: String, add: Boolean) {
    val repo = shelfRepository ?: return
    val item = resolveAudioMediaItem(contentState.value.detail?.item, siteId, route)
    viewModelScope.launch(dispatchers.io) {
        if (add) {
            repo.addItem(
                shelfId = shelfId,
                item = ShelfItem(
                    shelfId = shelfId,
                    siteId = siteId,
                    mediaId = route.mediaId,
                    url = item.url.ifBlank { route.url },
                    kind = MediaKind.AUDIO,
                    title = item.title,
                    coverUrl = item.coverUrl.ifBlank { route.coverUrl },
                    addedAt = clockMs(),
                ),
            )
        } else {
            repo.removeItem(shelfId, siteId, route.mediaId)
        }
    }
}

fun AudioWorkViewModel.createShelfAndAdd(name: String) {
    val repo = shelfRepository ?: return
    val trimmed = name.trim()
    if (trimmed.isEmpty()) return
    val item = resolveAudioMediaItem(contentState.value.detail?.item, siteId, route)
    viewModelScope.launch(dispatchers.io) {
        val created = repo.createShelf(name = trimmed)
        repo.addItem(
            shelfId = created.id,
            item = ShelfItem(
                shelfId = created.id,
                siteId = siteId,
                mediaId = route.mediaId,
                url = item.url.ifBlank { route.url },
                kind = MediaKind.AUDIO,
                title = item.title,
                coverUrl = item.coverUrl.ifBlank { route.coverUrl },
                addedAt = clockMs(),
            ),
        )
        _messages.tryEmit("已加入片单「${created.name}」")
    }
}
