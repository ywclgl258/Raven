package com.raven.app.shared.library.data

import com.raven.app.shared.bridge.CbzInspectModel
import com.raven.app.shared.bridge.DbInvalidationEventModel
import com.raven.app.shared.bridge.LibrarySearchHitModel
import com.raven.app.shared.bridge.RavenCoreBridge
import com.raven.app.shared.library.model.DownloadItemState
import com.raven.app.shared.library.model.DownloadStatus
import com.raven.app.shared.library.model.LibraryFavoriteItem
import com.raven.app.shared.library.model.ShelfSummary
import com.raven.app.shared.library.model.SmartShelfRule
import com.raven.app.shared.library.model.SubscriptionSummary
import com.raven.app.shared.library.model.WATCH_LATER_SHELF_ID
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlin.time.Clock

/**
 * Default [LibraryGateway] delegating DB/FTS4/favorites/CBZ/privacy operations to [RavenCoreBridge]
 * while keeping reactive in-memory collections for shelves, smart shelves, downloads, and
 * subscriptions until Rust exposes dedicated FFI tables for them.
 */
class BridgeLibraryGateway(
    private val bridge: RavenCoreBridge,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val nowMs: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) : LibraryGateway {
    override val dbInvalidations: Flow<DbInvalidationEventModel> = bridge.dbInvalidations

    private val favoritesCache = MutableStateFlow<LinkedHashMap<String, LibraryFavoriteItem>>(linkedMapOf())
    private val _shelves = MutableStateFlow(
        listOf(
            ShelfSummary(
                id = WATCH_LATER_SHELF_ID,
                name = "稍后再看",
                itemKeys = emptySet(),
                createdAtMs = 0L,
            ),
        ),
    )
    override val shelves: StateFlow<List<ShelfSummary>> = _shelves.asStateFlow()

    private val _smartShelves = MutableStateFlow<List<SmartShelfRule>>(emptyList())
    override val smartShelves: StateFlow<List<SmartShelfRule>> = _smartShelves.asStateFlow()

    private val _downloads = MutableStateFlow<List<DownloadItemState>>(emptyList())
    override val downloads: StateFlow<List<DownloadItemState>> = _downloads.asStateFlow()

    private val _subscriptions = MutableStateFlow<List<SubscriptionSummary>>(emptyList())
    override val subscriptions: StateFlow<List<SubscriptionSummary>> = _subscriptions.asStateFlow()

    override suspend fun searchLibrary(query: String, limit: Int): List<LibrarySearchHitModel> =
        withContext(ioDispatcher) {
            bridge.searchLibrary(query, limit)
        }

    override suspend fun listFavorites(): List<LibraryFavoriteItem> = withContext(ioDispatcher) {
        favoritesCache.value.values.sortedByDescending { it.addedAt }
    }

    override suspend fun upsertFavorite(item: LibraryFavoriteItem): Unit = withContext(ioDispatcher) {
        bridge.upsertFavorite(item.toRecordModel())
        favoritesCache.update { current ->
            LinkedHashMap(current).apply { put(item.key, item) }
        }
    }

    override suspend fun deleteFavorite(siteId: String, kind: String, targetId: String): Unit =
        withContext(ioDispatcher) {
            bridge.deleteFavorite(siteId, kind, targetId)
            val key = "$siteId|$kind|$targetId"
            favoritesCache.update { current ->
                LinkedHashMap(current).apply { remove(key) }
            }
            _shelves.update { list ->
                list.map { shelf ->
                    if (key in shelf.itemKeys) shelf.copy(itemKeys = shelf.itemKeys - key) else shelf
                }
            }
        }

    override suspend fun inspectCbzFile(path: String): CbzInspectModel = withContext(ioDispatcher) {
        bridge.inspectCbzFile(path)
    }

    override suspend fun setHiddenShelves(shelfIds: List<String>): Unit = withContext(ioDispatcher) {
        bridge.setHiddenShelves(shelfIds)
    }

    override suspend fun createShelf(name: String): ShelfSummary {
        val trimmed = name.trim()
        require(trimmed.isNotEmpty()) { "Shelf name must not be blank" }
        val created = ShelfSummary(
            id = "shelf-${nowMs()}-${_shelves.value.size + 1}",
            name = trimmed,
            itemKeys = emptySet(),
            createdAtMs = nowMs(),
        )
        _shelves.update { it + created }
        return created
    }

    override suspend fun deleteShelf(shelfId: String): Boolean {
        if (shelfId == WATCH_LATER_SHELF_ID) return false
        var removed = false
        _shelves.update { list ->
            val filtered = list.filterNot { it.id == shelfId }
            removed = filtered.size != list.size
            filtered
        }
        return removed
    }

    override suspend fun addItemToShelf(shelfId: String, itemKey: String) {
        _shelves.update { list ->
            list.map { shelf ->
                if (shelf.id == shelfId) shelf.copy(itemKeys = shelf.itemKeys + itemKey) else shelf
            }
        }
    }

    override suspend fun removeItemFromShelf(shelfId: String, itemKey: String) {
        _shelves.update { list ->
            list.map { shelf ->
                if (shelf.id == shelfId) shelf.copy(itemKeys = shelf.itemKeys - itemKey) else shelf
            }
        }
    }

    override suspend fun upsertSmartShelf(rule: SmartShelfRule) {
        _smartShelves.update { list ->
            val index = list.indexOfFirst { it.id == rule.id }
            if (index >= 0) list.toMutableList().apply { set(index, rule) } else list + rule
        }
    }

    override suspend fun deleteSmartShelf(ruleId: String) {
        _smartShelves.update { list -> list.filterNot { it.id == ruleId } }
    }

    override suspend fun upsertDownload(item: DownloadItemState) {
        _downloads.update { list ->
            val index = list.indexOfFirst { it.id == item.id }
            if (index >= 0) list.toMutableList().apply { set(index, item) } else list + item
        }
    }

    override suspend fun updateDownloadStatus(id: String, status: DownloadStatus, progress: Float?) {
        _downloads.update { list ->
            list.map { item ->
                if (item.id == id) {
                    item.copy(
                        status = status,
                        progress = (progress ?: item.progress).coerceIn(0f, 1f),
                    )
                } else {
                    item
                }
            }
        }
    }

    override suspend fun setDownloadPinnedKeep(id: String, pinnedKeep: Boolean) {
        _downloads.update { list ->
            list.map { item ->
                if (item.id == id) item.copy(pinnedKeep = pinnedKeep) else item
            }
        }
    }

    override suspend fun cleanupCompletedDownloads(): Int {
        var removedCount = 0
        _downloads.update { list ->
            val kept = list.filterNot { it.status == DownloadStatus.COMPLETED && !it.pinnedKeep }
            removedCount = list.size - kept.size
            kept
        }
        return removedCount
    }

    override suspend fun upsertSubscription(subscription: SubscriptionSummary) {
        _subscriptions.update { list ->
            val index = list.indexOfFirst { it.id == subscription.id }
            if (index >= 0) list.toMutableList().apply { set(index, subscription) } else list + subscription
        }
    }

    override suspend fun markSubscriptionRead(id: String) {
        _subscriptions.update { list ->
            list.map { sub ->
                if (sub.id == id) sub.copy(unreadCount = 0) else sub
            }
        }
    }

    override suspend fun markAllSubscriptionsRead() {
        _subscriptions.update { list -> list.map { it.copy(unreadCount = 0) } }
    }
}
