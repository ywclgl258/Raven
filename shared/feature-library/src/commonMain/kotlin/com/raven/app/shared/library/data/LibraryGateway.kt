package com.raven.app.shared.library.data

import com.raven.app.shared.bridge.CbzInspectModel
import com.raven.app.shared.bridge.DbInvalidationEventModel
import com.raven.app.shared.bridge.LibrarySearchHitModel
import com.raven.app.shared.library.model.DownloadItemState
import com.raven.app.shared.library.model.DownloadStatus
import com.raven.app.shared.library.model.LibraryFavoriteItem
import com.raven.app.shared.library.model.ShelfSummary
import com.raven.app.shared.library.model.SmartShelfRule
import com.raven.app.shared.library.model.SubscriptionSummary
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * Data boundary for `:shared:feature-library`, combining Rust FTS4/favorites/CBZ/privacy
 * operations with reactive shelf, download, and subscription state.
 */
interface LibraryGateway {
    val dbInvalidations: Flow<DbInvalidationEventModel>
    val shelves: StateFlow<List<ShelfSummary>>
    val smartShelves: StateFlow<List<SmartShelfRule>>
    val downloads: StateFlow<List<DownloadItemState>>
    val subscriptions: StateFlow<List<SubscriptionSummary>>

    suspend fun searchLibrary(query: String, limit: Int = 50): List<LibrarySearchHitModel>
    suspend fun listFavorites(): List<LibraryFavoriteItem>
    suspend fun upsertFavorite(item: LibraryFavoriteItem)
    suspend fun deleteFavorite(siteId: String, kind: String, targetId: String)
    suspend fun inspectCbzFile(path: String): CbzInspectModel
    suspend fun setHiddenShelves(shelfIds: List<String>)

    suspend fun createShelf(name: String): ShelfSummary
    suspend fun deleteShelf(shelfId: String): Boolean
    suspend fun addItemToShelf(shelfId: String, itemKey: String)
    suspend fun removeItemFromShelf(shelfId: String, itemKey: String)

    suspend fun upsertSmartShelf(rule: SmartShelfRule)
    suspend fun deleteSmartShelf(ruleId: String)

    suspend fun upsertDownload(item: DownloadItemState)
    suspend fun updateDownloadStatus(id: String, status: DownloadStatus, progress: Float? = null)
    suspend fun setDownloadPinnedKeep(id: String, pinnedKeep: Boolean)
    suspend fun cleanupCompletedDownloads(): Int

    suspend fun upsertSubscription(subscription: SubscriptionSummary)
    suspend fun markSubscriptionRead(id: String)
    suspend fun markAllSubscriptionsRead()
}
