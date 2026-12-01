package com.raven.app.feature.library

import com.raven.app.core.database.repository.ShelfRepository
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.Shelf
import com.raven.app.core.model.ShelfItem
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SmartShelf
import com.raven.app.core.model.SmartShelfFilterSpec
import com.raven.app.core.model.SmartShelfRule
import kotlinx.coroutines.flow.first

internal class LibraryHubShelves(private val repository: ShelfRepository) {
    suspend fun removeFromWatchLater(item: ShelfItem): String {
        repository.removeItem(Shelf.WATCH_LATER_ID, item.siteId, item.mediaId)
        return "已从稍后观看移除「${item.title}」"
    }

    suspend fun create(name: String, note: String, pinned: Boolean): String {
        val shelf = repository.createShelf(name = name, note = note, isPinned = pinned)
        return "已创建片单「${shelf.name}」"
    }

    suspend fun update(id: String, name: String, note: String, pinned: Boolean): String {
        val rename = name.takeUnless { id == Shelf.WATCH_LATER_ID }
        val shelf = repository.updateShelf(shelfId = id, name = rename, note = note, isPinned = pinned)
        return "已更新片单「${shelf.name}」"
    }

    suspend fun togglePinned(shelf: Shelf): String? {
        repository.updateShelf(shelfId = shelf.id, isPinned = !shelf.isPinned)
        return null
    }

    suspend fun delete(id: String): String {
        repository.deleteShelf(id)
        return "已删除片单"
    }

    suspend fun saveSmart(
        id: String,
        name: String,
        rule: SmartShelfRule,
        mediaKindFilter: MediaKind?,
        siteIdFilter: SiteId?,
        pinned: Boolean,
        filterSpec: SmartShelfFilterSpec,
    ): String {
        val createdAt = if (id.isNotBlank()) repository.observeSmartShelf(id).first()?.createdAt ?: 0L else 0L
        val shelf = repository.saveSmartShelf(
            SmartShelf(
                id = id,
                name = name,
                rule = rule,
                mediaKindFilter = mediaKindFilter,
                siteIdFilter = siteIdFilter,
                isPinned = pinned,
                createdAt = createdAt,
                filterSpec = filterSpec,
            ),
        )
        return if (id.isBlank()) "已创建智能片单「${shelf.name}」" else "已更新智能片单「${shelf.name}」"
    }

    suspend fun deleteSmart(id: String): String {
        repository.deleteSmartShelf(id)
        return "已删除智能片单"
    }
}
