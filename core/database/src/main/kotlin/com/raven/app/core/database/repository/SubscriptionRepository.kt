package com.raven.app.core.database.repository

import com.raven.app.core.database.DatabaseTransactionRunner
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.dao.InboxDismissedDao
import com.raven.app.core.database.dao.LibraryQueryDao
import com.raven.app.core.database.dao.SavedSearchDao
import com.raven.app.core.database.dao.SeriesFollowDao
import com.raven.app.core.database.dao.TagSubscriptionDao
import com.raven.app.core.database.dao.UpdateInboxDao
import com.raven.app.core.model.InboxSourceKind
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagSubscription
import com.raven.app.core.model.UpdateInboxItem
import kotlinx.coroutines.flow.Flow

/**
 * Manages per-site tag/author subscriptions (with manual sort order), multi-site saved searches,
 * and the unified update inbox (read/unread/mark-all-read).
 */
class SubscriptionRepository(
    private val tagSubscriptionDao: TagSubscriptionDao? = null,
    private val savedSearchDao: SavedSearchDao? = null,
    private val updateInboxDao: UpdateInboxDao? = null,
    private val transactionRunner: DatabaseTransactionRunner,
    private val clock: () -> Long = System::currentTimeMillis,
    private val seriesFollowDao: SeriesFollowDao? = null,
    private val inboxDismissedDao: InboxDismissedDao? = null,
    private val privateLibrary: PrivateLibraryAccess? = null,
    private val libraryQueryDao: LibraryQueryDao? = null,
) {
    private val inboxStore = SubscriptionInboxStore(
        updateInboxDao, inboxDismissedDao, transactionRunner, clock, privateLibrary, libraryQueryDao,
    )
    private val tagStore = SubscriptionTagStore(
        tagSubscriptionDao, updateInboxDao, inboxDismissedDao, transactionRunner, clock, libraryQueryDao, privateLibrary,
    )
    internal val savedSearchStore = SubscriptionSavedSearchStore(
        savedSearchDao, updateInboxDao, inboxDismissedDao, transactionRunner, clock, privateLibrary, inboxStore,
    )
    internal val seriesStore = SubscriptionSeriesFollowStore(
        seriesFollowDao, updateInboxDao, inboxDismissedDao, transactionRunner, clock,
        privateLibrary, inboxStore,
    )

    // ---- Tag subscriptions ----

    fun observeAllSubscriptions(): Flow<List<TagSubscription>> = tagStore.observeAllSubscriptions()

    fun observeSubscriptions(siteId: SiteId): Flow<List<TagSubscription>> = tagStore.observeSubscriptions(siteId)

    fun observeIsSubscribed(
        siteId: SiteId,
        slug: String,
        scope: SearchScope = SearchScope.TAG,
    ): Flow<Boolean> = tagStore.observeIsSubscribed(siteId, slug, scope)

    suspend fun subscribe(subscription: TagSubscription): TagSubscription = tagStore.subscribe(subscription)

    suspend fun unsubscribe(
        siteId: SiteId,
        slug: String,
        scope: SearchScope = SearchScope.TAG,
    ) = tagStore.unsubscribe(siteId, slug, scope)

    suspend fun toggleSubscription(subscription: TagSubscription): Boolean = tagStore.toggleSubscription(subscription)

    suspend fun renameSubscription(
        siteId: SiteId,
        slug: String,
        scope: SearchScope = SearchScope.TAG,
        newLabel: String,
    ) = tagStore.renameSubscription(siteId, slug, scope, newLabel)

    suspend fun moveSubscription(siteId: SiteId, fromIndex: Int, toIndex: Int): Boolean =
        tagStore.moveSubscription(siteId, fromIndex, toIndex)

    suspend fun reorderSubscriptions(
        siteId: SiteId,
        orderedKeys: List<Pair<String, SearchScope>>,
    ) = tagStore.reorderSubscriptions(siteId, orderedKeys)

    suspend fun clearSubscriptions(siteId: SiteId) = tagStore.clearSubscriptions(siteId)

    suspend fun updateTagSubscriptionSchedule(
        siteId: SiteId,
        slug: String,
        scope: SearchScope = SearchScope.TAG,
        lastCheckedAt: Long?,
        avgUpdateIntervalMs: Long?,
        nextCheckAfterMs: Long?,
    ) = tagStore.updateTagSubscriptionSchedule(
        siteId, slug, scope, lastCheckedAt, avgUpdateIntervalMs, nextCheckAfterMs,
    )

    // ---- Saved searches ----





    suspend fun updateLastCheckedAt(id: String, checkedAt: Long = clock()) =
        savedSearchStore.updateLastCheckedAt(id, checkedAt)

    /** Commit each responding site's baseline with its inbox entries, including a successful empty page. */


    fun observeInbox(): Flow<List<UpdateInboxItem>> = inboxStore.observeInbox()

    fun observeUnreadInbox(includeUnlocked: Boolean = true): Flow<List<UpdateInboxItem>> =
        inboxStore.observeUnreadInbox(includeUnlocked)

    fun observeUnreadCount(includeUnlocked: Boolean = true): Flow<Int> =
        inboxStore.observeUnreadCount(includeUnlocked)

    fun observeUnreadCountBySourceKind(sourceKind: InboxSourceKind): Flow<Int> =
        inboxStore.observeUnreadCountBySourceKind(sourceKind)

    fun observeInboxBySource(
        sourceKind: InboxSourceKind,
        sourceId: String,
    ): Flow<List<UpdateInboxItem>> = inboxStore.observeInboxBySource(sourceKind, sourceId)

    fun observeInboxBySite(siteId: SiteId): Flow<List<UpdateInboxItem>> = inboxStore.observeInboxBySite(siteId)

    suspend fun upsertInboxItems(items: List<UpdateInboxItem>) = inboxStore.upsertInboxItems(items)

    suspend fun markRead(id: String) = inboxStore.markRead(id)

    suspend fun markRead(ids: Collection<String>) = inboxStore.markRead(ids)

    suspend fun markUnread(id: String) = inboxStore.markUnread(id)

    suspend fun markAllRead() = inboxStore.markAllRead()

    suspend fun markAllReadBySourceKind(sourceKind: InboxSourceKind) = inboxStore.markAllReadBySourceKind(sourceKind)

    suspend fun markAllReadBySource(sourceKind: InboxSourceKind, sourceId: String) =
        inboxStore.markAllReadBySource(sourceKind, sourceId)

    suspend fun deleteInboxItem(id: String) = inboxStore.deleteInboxItem(id)

    suspend fun dismissInboxItem(entry: UpdateInboxItem) = inboxStore.dismissInboxItem(entry)

    suspend fun dismissedInboxKeys(sourceKind: InboxSourceKind, sourceId: String): Set<String> =
        inboxStore.dismissedInboxKeys(sourceKind, sourceId)

    suspend fun clearInboxBySource(sourceKind: InboxSourceKind, sourceId: String) =
        inboxStore.clearInboxBySource(sourceKind, sourceId)

    // ---- Series follows (按作品追更) ----



    /**
     * Appends one completed chapter ID to the existing follow transactionally. Timestamps and
     * previously seen chapter IDs are untouched; a no-op when the follow row is absent.
     */





    companion object {
        const val MAX_SAVED_SEARCH_NAME_LENGTH: Int = 80
        internal const val SQLITE_BIND_CHUNK_SIZE: Int = 500
        internal const val MAX_DISMISSED_INBOX_KEYS: Int = 4_000
    }
}
