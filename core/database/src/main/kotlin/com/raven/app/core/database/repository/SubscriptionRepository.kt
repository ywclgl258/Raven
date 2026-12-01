package com.raven.app.core.database.repository

import kotlinx.coroutines.flow.first
import com.raven.app.core.model.MediaItem
import com.raven.app.core.database.DatabaseTransactionRunner
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.filterLibraryMedia
import com.raven.app.core.database.withLibraryVisibility
import com.raven.app.core.database.dao.LibraryQueryDao
import com.raven.app.core.database.dao.SavedSearchDao
import com.raven.app.core.database.dao.TagSubscriptionDao
import com.raven.app.core.database.dao.SeriesFollowDao
import com.raven.app.core.database.dao.InboxDismissedDao
import com.raven.app.core.database.dao.UpdateInboxDao
import com.raven.app.core.database.entity.InboxDismissedEntity
import com.raven.app.core.database.mapper.toDomain
import com.raven.app.core.database.mapper.toEntity
import com.raven.app.core.model.InboxSourceKind
import com.raven.app.core.model.SavedSearch
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagSubscription
import com.raven.app.core.model.SeriesFollow
import com.raven.app.core.model.UpdateInboxItem
import java.util.UUID
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/**
 * Manages per-site tag/author subscriptions (with manual sort order), multi-site saved searches,
 * and the unified update inbox (read/unread/mark-all-read).
 */
class SubscriptionRepository(
    private val tagSubscriptionDao: TagSubscriptionDao,
    private val savedSearchDao: SavedSearchDao,
    private val updateInboxDao: UpdateInboxDao,
    private val transactionRunner: DatabaseTransactionRunner,
    private val clock: () -> Long = System::currentTimeMillis,
    private val seriesFollowDao: SeriesFollowDao? = null,
    private val inboxDismissedDao: InboxDismissedDao? = null,
    private val privateLibrary: PrivateLibraryAccess? = null,
    private val libraryQueryDao: LibraryQueryDao? = null,
) {
    // ---- Tag subscriptions ----

    fun observeAllSubscriptions(): Flow<List<TagSubscription>> =
        tagSubscriptionDao.observeAll().map { rows -> rows.map { it.toDomain() } }
            .filterLibraryMedia(privateLibrary, TagSubscription::siteId, { "" })

    fun observeSubscriptions(siteId: SiteId): Flow<List<TagSubscription>> =
        tagSubscriptionDao.observeBySite(siteId.value).map { rows -> rows.map { it.toDomain() } }
            .filterLibraryMedia(privateLibrary, TagSubscription::siteId, { "" })

    fun observeIsSubscribed(
        siteId: SiteId,
        slug: String,
        scope: SearchScope = SearchScope.TAG,
    ): Flow<Boolean> =
        tagSubscriptionDao.observeExists(siteId.value, slug, scope).withLibraryVisibility(privateLibrary) { exists, policy ->
            exists && policy?.allowsSite(siteId) != false
        }

    suspend fun subscribe(subscription: TagSubscription): TagSubscription {
        val cleanSlug = subscription.slug.trim()
        require(cleanSlug.isNotEmpty()) { "TagSubscription.slug must not be blank" }
        return transactionRunner {
            val existing = tagSubscriptionDao.getOne(
                subscription.siteId.value,
                cleanSlug,
                subscription.scope,
            )
            val sortOrder = existing?.sortOrder
                ?: ((tagSubscriptionDao.getMaxSortOrder(subscription.siteId.value) ?: -1) + 1)
            val prepared = subscription.copy(
                slug = cleanSlug,
                label = subscription.label.trim().ifBlank { existing?.label ?: cleanSlug },
                sortOrder = sortOrder,
                createdAt = existing?.createdAt
                    ?: subscription.createdAt.takeIf { it > 0L }
                    ?: clock(),
            )
            tagSubscriptionDao.upsert(prepared.toEntity())
            prepared
        }
    }

    suspend fun unsubscribe(
        siteId: SiteId,
        slug: String,
        scope: SearchScope = SearchScope.TAG,
    ) {
        transactionRunner { deleteSubscription(siteId, slug.trim(), scope) }
    }

    private suspend fun deleteSubscription(siteId: SiteId, slug: String, scope: SearchScope) {
        tagSubscriptionDao.delete(siteId.value, slug, scope)
        updateInboxDao.deleteBySource(InboxSourceKind.TAG_SUBSCRIPTION, "${siteId.value}:${scope.name}:$slug")
        inboxDismissedDao?.deleteBySource(InboxSourceKind.TAG_SUBSCRIPTION, "${siteId.value}:${scope.name}:$slug")
    }

    /**
     * Toggles a tag subscription. Returns `true` if now subscribed, `false` if unsubscribed.
     */
    suspend fun toggleSubscription(subscription: TagSubscription): Boolean {
        val cleanSlug = subscription.slug.trim()
        require(cleanSlug.isNotEmpty()) { "TagSubscription.slug must not be blank" }
        return transactionRunner {
            val existing = tagSubscriptionDao.getOne(
                subscription.siteId.value,
                cleanSlug,
                subscription.scope,
            )
            if (existing != null) {
                deleteSubscription(subscription.siteId, cleanSlug, subscription.scope)
                false
            } else {
                val nextOrder = (tagSubscriptionDao.getMaxSortOrder(subscription.siteId.value) ?: -1) + 1
                val prepared = subscription.copy(
                    slug = cleanSlug,
                    label = subscription.label.trim().ifBlank { cleanSlug },
                    sortOrder = nextOrder,
                    createdAt = subscription.createdAt.takeIf { it > 0L } ?: clock(),
                )
                tagSubscriptionDao.upsert(prepared.toEntity())
                true
            }
        }
    }

    suspend fun renameSubscription(
        siteId: SiteId,
        slug: String,
        scope: SearchScope = SearchScope.TAG,
        newLabel: String,
    ) {
        val cleanSlug = slug.trim()
        val label = newLabel.trim().ifBlank { cleanSlug }
        tagSubscriptionDao.updateLabel(siteId.value, cleanSlug, scope, label)
    }

    suspend fun moveSubscription(siteId: SiteId, fromIndex: Int, toIndex: Int): Boolean {
        if (fromIndex == toIndex) return false
        return transactionRunner {
            val list = tagSubscriptionDao.getBySite(siteId.value).toMutableList()
            if (fromIndex !in list.indices || toIndex !in list.indices) return@transactionRunner false
            val moved = list.removeAt(fromIndex)
            list.add(toIndex, moved)
            list.forEachIndexed { index, entity ->
                if (entity.sortOrder != index) {
                    tagSubscriptionDao.updateSortOrder(entity.siteId, entity.slug, entity.scope, index)
                }
            }
            true
        }
    }

    suspend fun reorderSubscriptions(
        siteId: SiteId,
        orderedKeys: List<Pair<String, SearchScope>>,
    ) {
        transactionRunner {
            val existing = tagSubscriptionDao.getBySite(siteId.value)
            val byKey = existing.associateBy { it.slug to it.scope }
            val ordered = buildList {
                val seen = mutableSetOf<Pair<String, SearchScope>>()
                for (key in orderedKeys) {
                    val entity = byKey[key]
                    if (entity != null && seen.add(key)) add(entity)
                }
                for (entity in existing) {
                    val key = entity.slug to entity.scope
                    if (seen.add(key)) add(entity)
                }
            }
            ordered.forEachIndexed { index, entity ->
                if (entity.sortOrder != index) {
                    tagSubscriptionDao.updateSortOrder(entity.siteId, entity.slug, entity.scope, index)
                }
            }
        }
    }

    suspend fun clearSubscriptions(siteId: SiteId) {
        tagSubscriptionDao.deleteBySite(siteId.value)
    }

    suspend fun updateTagSubscriptionSchedule(
        siteId: SiteId,
        slug: String,
        scope: SearchScope = SearchScope.TAG,
        lastCheckedAt: Long?,
        avgUpdateIntervalMs: Long?,
        nextCheckAfterMs: Long?,
    ) {
        val cleanSlug = slug.trim()
        if (cleanSlug.isEmpty()) return
        if (libraryQueryDao != null) {
            libraryQueryDao.updateTagSubscriptionSchedule(
                siteId = siteId.value,
                slug = cleanSlug,
                scope = scope,
                lastCheckedAt = lastCheckedAt,
                avgUpdateIntervalMs = avgUpdateIntervalMs,
                nextCheckAfterMs = nextCheckAfterMs,
            )
        } else {
            transactionRunner {
                val existing = tagSubscriptionDao.getOne(siteId.value, cleanSlug, scope) ?: return@transactionRunner
                tagSubscriptionDao.upsert(
                    existing.copy(
                        lastCheckedAt = lastCheckedAt,
                        avgUpdateIntervalMs = avgUpdateIntervalMs,
                        nextCheckAfterMs = nextCheckAfterMs,
                    ),
                )
            }
        }
    }

    // ---- Saved searches ----

    fun observeSavedSearches(): Flow<List<SavedSearch>> =
        savedSearchDao.observeAll().withLibraryVisibility(privateLibrary) { rows, policy ->
            rows.map { it.toDomain() }.filter { search -> search.siteIds.none { policy?.allowsSite(it) == false } }
        }

    fun observeSavedSearch(id: String): Flow<SavedSearch?> =
        savedSearchDao.observeById(id).withLibraryVisibility(privateLibrary) { row, policy ->
            row?.toDomain()?.takeIf { search -> search.siteIds.none { policy?.allowsSite(it) == false } }
        }

    suspend fun saveSavedSearch(search: SavedSearch): SavedSearch {
        val cleanName = search.name.trim()
        require(cleanName.length in 1..MAX_SAVED_SEARCH_NAME_LENGTH) {
            "SavedSearch name must be 1..$MAX_SAVED_SEARCH_NAME_LENGTH characters"
        }
        require(search.siteIds.isNotEmpty()) { "SavedSearch must target at least one site" }
        val prepared = search.copy(
            id = search.id.trim().ifBlank { UUID.randomUUID().toString() },
            name = cleanName,
            query = search.query.trim(),
            siteIds = search.siteIds.distinct(),
            createdAt = search.createdAt.takeIf { it > 0L } ?: clock(),
        )
        savedSearchDao.upsert(prepared.toEntity())
        return prepared
    }

    suspend fun renameSavedSearch(id: String, name: String) {
        val cleanName = name.trim()
        require(cleanName.length in 1..MAX_SAVED_SEARCH_NAME_LENGTH) {
            "SavedSearch name must be 1..$MAX_SAVED_SEARCH_NAME_LENGTH characters"
        }
        savedSearchDao.updateName(id, cleanName)
    }

    suspend fun updateLastCheckedAt(id: String, checkedAt: Long = clock()) {
        savedSearchDao.updateLastCheckedAt(id, checkedAt)
    }

    /** Commit each responding site's baseline with its inbox entries, including a successful empty page. */
    suspend fun recordSavedSearchResults(
        search: SavedSearch,
        succeeded: Set<SiteId>,
        items: List<MediaItem>,
        now: Long,
    ): Pair<Int, Boolean> = transactionRunner {
        val row = savedSearchDao.getById(search.id) ?: return@transactionRunner 0 to false
        val sites = succeeded.map { it.value }.intersect(row.siteIds.toSet())
        val kind = InboxSourceKind.SAVED_SEARCH
        val knownKeys = updateInboxDao.observeBySource(kind, row.id).first().mapTo(mutableSetOf()) {
            it.siteId + ":" + it.mediaId
        }
        knownKeys += dismissedInboxKeys(kind, row.id)
        // Old databases and backups can prove a site's success via observed or dismissed results.
        val previous = row.baselinedSiteIds.toMutableSet()
        if (row.lastCheckedAt != null) knownKeys.mapTo(previous) { it.substringBefore(':') }
        val entries = items.filter { it.siteId.value in sites && knownKeys.add(it.compositeKey) }.mapIndexed { index, item ->
            UpdateInboxItem(
                id = "${kind.name}:${row.id}:${item.compositeKey}", sourceKind = kind, sourceId = row.id,
                sourceLabel = row.name, item = item, discoveredAt = (now - index).coerceAtLeast(0L),
                isRead = item.siteId.value !in previous,
            )
        }
        upsertInboxItems(entries)
        savedSearchDao.upsert(row.copy(
            lastCheckedAt = maxOf(row.lastCheckedAt ?: 0L, now),
            baselinedSiteIds = row.siteIds.filter { it in previous || it in sites },
        ))
        entries.count { !it.isRead } to sites.any { it !in previous }
    }

    suspend fun deleteSavedSearch(id: String) {
        transactionRunner {
            savedSearchDao.deleteById(id)
            updateInboxDao.deleteBySource(InboxSourceKind.SAVED_SEARCH, id)
            inboxDismissedDao?.deleteBySource(InboxSourceKind.SAVED_SEARCH, id)
        }
    }

    // ---- Unified update inbox ----

    fun observeInbox(): Flow<List<UpdateInboxItem>> =
        updateInboxDao.observeAll().map { rows -> rows.map { it.toDomain() } }
            .filterInboxVisibility(includeUnlocked = true)

    fun observeUnreadInbox(includeUnlocked: Boolean = true): Flow<List<UpdateInboxItem>> =
        updateInboxDao.observeUnread().map { rows -> rows.map { it.toDomain() } }
            .filterInboxVisibility(includeUnlocked = includeUnlocked)

    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeUnreadCount(includeUnlocked: Boolean = true): Flow<Int> = when {
        privateLibrary == null -> updateInboxDao.observeUnreadCount()
        libraryQueryDao != null -> privateLibrary.observe(includeUnlocked).flatMapLatest { policy ->
            if (policy.restoring) {
                flowOf(0)
            } else {
                val hidden = policy.hiddenSiteIds.map { it.value }
                libraryQueryDao.observeVisibleUnreadInboxCount(
                    hiddenSites = hidden.ifEmpty { listOf("") },
                    noHiddenSites = hidden.isEmpty(),
                    revealPrivate = policy.revealPrivate,
                )
            }
        }
        else -> observeUnreadInbox(includeUnlocked).map { rows -> rows.size }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeUnreadCountBySourceKind(sourceKind: InboxSourceKind): Flow<Int> = when {
        privateLibrary == null -> updateInboxDao.observeUnreadCountBySourceKind(sourceKind)
        libraryQueryDao != null -> privateLibrary.observe(includeUnlocked = true).flatMapLatest { policy ->
            if (policy.restoring) {
                flowOf(0)
            } else {
                val hidden = policy.hiddenSiteIds.map { it.value }
                libraryQueryDao.observeVisibleUnreadInboxCountBySourceKind(
                    sourceKind = sourceKind,
                    hiddenSites = hidden.ifEmpty { listOf("") },
                    noHiddenSites = hidden.isEmpty(),
                    revealPrivate = policy.revealPrivate,
                )
            }
        }
        else -> observeUnreadInbox().map { rows -> rows.count { it.sourceKind == sourceKind } }
    }

    fun observeInboxBySource(
        sourceKind: InboxSourceKind,
        sourceId: String,
    ): Flow<List<UpdateInboxItem>> =
        updateInboxDao.observeBySource(sourceKind, sourceId).map { rows -> rows.map { it.toDomain() } }
            .filterInboxVisibility(includeUnlocked = true)

    fun observeInboxBySite(siteId: SiteId): Flow<List<UpdateInboxItem>> =
        updateInboxDao.observeBySite(siteId.value).map { rows -> rows.map { it.toDomain() } }
            .filterInboxVisibility(includeUnlocked = true)

    private fun Flow<List<UpdateInboxItem>>.filterInboxVisibility(includeUnlocked: Boolean): Flow<List<UpdateInboxItem>> =
        withLibraryVisibility(privateLibrary, includeUnlocked) { items, policy ->
            if (policy == null) items
            else items.filter { entry ->
                if (!policy.allowsMedia(entry.item.siteId, entry.item.id)) return@filter false
                if (entry.sourceKind == InboxSourceKind.SERIES_FOLLOW) {
                    val prefix = "${entry.item.siteId.value}:"
                    val seriesId = entry.sourceId.removePrefix(prefix).takeIf { it.isNotBlank() && it != entry.sourceId }
                    if (seriesId != null && !policy.allowsMedia(entry.item.siteId, seriesId)) return@filter false
                }
                true
            }
        }

    /**
     * Upserts newly discovered inbox entries while preserving `isRead = true` for any item
     * already marked read locally.
     */
    suspend fun upsertInboxItems(items: List<UpdateInboxItem>) {
        if (items.isEmpty()) return
        transactionRunner {
            val normalized = items.map { entry ->
                if (entry.id.isNotBlank()) entry
                else entry.copy(
                    id = "${entry.sourceKind.name}:${entry.sourceId}:${entry.item.compositeKey}",
                )
            }
            val existingById = normalized
                .map { it.id }
                .distinct()
                .chunked(SQLITE_BIND_CHUNK_SIZE)
                .flatMap { chunk -> updateInboxDao.getByIds(chunk) }
                .associateBy { it.id }

            val merged = normalized.map { entry ->
                val existing = existingById[entry.id]
                val effective = if (existing != null) {
                    entry.copy(
                        isRead = existing.isRead || entry.isRead,
                        discoveredAt = maxOf(existing.discoveredAt, entry.discoveredAt),
                    )
                } else {
                    entry
                }
                effective.toEntity()
            }
            updateInboxDao.upsertAll(merged)
            updateInboxDao.prune(UpdateInboxDao.MAX_INBOX_ITEMS)
        }
    }

    suspend fun markRead(id: String) {
        updateInboxDao.setRead(id, isRead = true)
    }

    suspend fun markRead(ids: Collection<String>) {
        if (ids.isEmpty()) return
        transactionRunner {
            ids.distinct().chunked(SQLITE_BIND_CHUNK_SIZE).forEach { chunk ->
                updateInboxDao.markReadByIds(chunk)
            }
        }
    }

    suspend fun markUnread(id: String) {
        updateInboxDao.setRead(id, isRead = false)
    }

    suspend fun markAllRead() {
        updateInboxDao.markAllRead()
    }

    suspend fun markAllReadBySourceKind(sourceKind: InboxSourceKind) {
        updateInboxDao.markAllReadBySourceKind(sourceKind)
    }

    suspend fun markAllReadBySource(sourceKind: InboxSourceKind, sourceId: String) {
        updateInboxDao.markAllReadBySource(sourceKind, sourceId)
    }

    suspend fun deleteInboxItem(id: String) {
        updateInboxDao.deleteById(id)
    }

    /**
     * Removes an inbox entry and remembers it as dismissed, so the next sync does not re-add the
     * same item as "newly discovered".
     */
    suspend fun dismissInboxItem(entry: UpdateInboxItem) {
        val dao = inboxDismissedDao ?: run {
            updateInboxDao.deleteById(entry.id)
            return
        }
        transactionRunner {
            updateInboxDao.deleteById(entry.id)
            dao.upsert(
                InboxDismissedEntity(
                    entryKey = "${entry.sourceKind.name}:${entry.sourceId}:${entry.item.compositeKey}",
                    sourceKind = entry.sourceKind,
                    sourceId = entry.sourceId,
                    itemKey = entry.item.compositeKey,
                    dismissedAt = clock(),
                ),
            )
            dao.prune(MAX_DISMISSED_INBOX_KEYS)
        }
    }

    suspend fun dismissedInboxKeys(sourceKind: InboxSourceKind, sourceId: String): Set<String> =
        inboxDismissedDao?.itemKeysForSource(sourceKind, sourceId)?.toSet() ?: emptySet()

    suspend fun clearInboxBySource(sourceKind: InboxSourceKind, sourceId: String) {
        updateInboxDao.deleteBySource(sourceKind, sourceId)
    }

    // ---- Series follows (按作品追更) ----

    fun observeSeriesFollows(): Flow<List<SeriesFollow>> {
        val dao = seriesFollowDao ?: return kotlinx.coroutines.flow.flowOf(emptyList())
        return dao.observeAll().map { rows -> rows.map { it.toDomain() } }
            .filterLibraryMedia(privateLibrary, SeriesFollow::siteId, SeriesFollow::seriesId)
    }

    fun observeSeriesFollows(siteId: com.raven.app.core.model.SiteId): Flow<List<SeriesFollow>> {
        val dao = seriesFollowDao ?: return kotlinx.coroutines.flow.flowOf(emptyList())
        return dao.observeBySite(siteId.value).map { rows -> rows.map { it.toDomain() } }
            .filterLibraryMedia(privateLibrary, SeriesFollow::siteId, SeriesFollow::seriesId)
    }

    suspend fun followSeries(follow: SeriesFollow, chapters: List<com.raven.app.core.model.MediaItem>) {
        validateSeriesCatalog(follow, chapters)
        val dao = requireNotNull(seriesFollowDao) { "seriesFollowDao is required" }
        transactionRunner {
            if (dao.getOne(follow.siteId.value, follow.seriesId) != null) return@transactionRunner
            val checkedAt = clock()
            val prepared = follow.copy(
                title = follow.title.trim().ifBlank { follow.seriesId },
                createdAt = checkedAt,
                lastCheckedAt = checkedAt,
                seenChapterIds = chapters.map { it.id }.distinct(),
            )
            dao.upsert(prepared.toEntity())
        }
    }

    /**
     * Appends one completed chapter ID to the existing follow transactionally. Timestamps and
     * previously seen chapter IDs are untouched; a no-op when the follow row is absent.
     */
    suspend fun recordSeriesChapterRead(siteId: SiteId, seriesId: String, chapterId: String): Boolean {
        require(seriesId.isNotBlank() && chapterId.isNotBlank()) { "章节标识为空，无法记录已读" }
        val dao = requireNotNull(seriesFollowDao) { "seriesFollowDao is required" }
        return transactionRunner {
            val existing = dao.getOne(siteId.value, seriesId) ?: return@transactionRunner false
            if (chapterId in existing.seenChapterIds) return@transactionRunner true
            dao.updateSeen(
                siteId.value,
                seriesId,
                (existing.seenChapterIds + chapterId).distinct(),
            )
            true
        }
    }
    suspend fun syncSeries(follow: SeriesFollow, chapters: List<com.raven.app.core.model.MediaItem>): Int {
        validateSeriesCatalog(follow, chapters)
        val dao = requireNotNull(seriesFollowDao) { "seriesFollowDao is required" }
        return transactionRunner {
            val existing = dao.getOne(follow.siteId.value, follow.seriesId) ?: return@transactionRunner 0
            if (existing.createdAt != follow.createdAt) return@transactionRunner 0
            val seen = existing.seenChapterIds.toSet()
            val newChapters = chapters.filter { it.id !in seen }.distinctBy { it.id }
            if (newChapters.isNotEmpty()) {
                val sourceId = "${follow.siteId.value}:${follow.seriesId}"
                val items = newChapters.map { ch ->
                    com.raven.app.core.model.UpdateInboxItem(
                        id = "SERIES_FOLLOW:$sourceId:${ch.compositeKey}",
                        sourceKind = com.raven.app.core.model.InboxSourceKind.SERIES_FOLLOW,
                        sourceId = sourceId,
                        sourceLabel = follow.title.ifBlank { existing.title },
                        item = ch,
                        discoveredAt = clock(),
                        isRead = false,
                    )
                }
                upsertInboxItems(items)
                dao.updateSeen(
                    follow.siteId.value,
                    follow.seriesId,
                    (existing.seenChapterIds + newChapters.map { it.id }).distinct(),
                )
            }
            dao.updateLastChecked(follow.siteId.value, follow.seriesId, clock())
            newChapters.size
        }
    }

    private fun validateSeriesCatalog(follow: SeriesFollow, chapters: List<com.raven.app.core.model.MediaItem>) {
        require(follow.seriesId.isNotBlank() && chapters.isNotEmpty()) { "章节目录为空，请稍后重试" }
        require(chapters.all { it.siteId == follow.siteId && it.kind.isGallery && it.id.isNotBlank() }) { "章节目录无效，请稍后重试" }
    }

    suspend fun setSeriesAutoDownload(siteId: SiteId, seriesId: String, autoDownload: Boolean) {
        val dao = requireNotNull(seriesFollowDao) { "seriesFollowDao is required" }
        dao.setAutoDownload(siteId.value, seriesId, autoDownload)
    }

    suspend fun updateSeriesFollowSchedule(
        siteId: SiteId,
        seriesId: String,
        lastCheckedAt: Long? = null,
        avgUpdateIntervalMs: Long?,
        nextCheckAfterMs: Long?,
    ) {
        if (seriesId.isBlank()) return
        if (libraryQueryDao != null) {
            libraryQueryDao.updateSeriesFollowSchedule(
                siteId = siteId.value,
                seriesId = seriesId,
                lastCheckedAt = lastCheckedAt,
                avgUpdateIntervalMs = avgUpdateIntervalMs,
                nextCheckAfterMs = nextCheckAfterMs,
            )
        } else {
            val dao = seriesFollowDao ?: return
            transactionRunner {
                val existing = dao.getOne(siteId.value, seriesId) ?: return@transactionRunner
                dao.upsert(
                    existing.copy(
                        lastCheckedAt = lastCheckedAt ?: existing.lastCheckedAt,
                        avgUpdateIntervalMs = avgUpdateIntervalMs,
                        nextCheckAfterMs = nextCheckAfterMs,
                    ),
                )
            }
        }
    }

    suspend fun unfollowSeries(siteId: com.raven.app.core.model.SiteId, seriesId: String) {
        val dao = seriesFollowDao ?: return
        transactionRunner {
            dao.delete(siteId.value, seriesId)
            updateInboxDao.deleteBySource(com.raven.app.core.model.InboxSourceKind.SERIES_FOLLOW, "${siteId.value}:$seriesId")
            inboxDismissedDao?.deleteBySource(
                com.raven.app.core.model.InboxSourceKind.SERIES_FOLLOW,
                "${siteId.value}:$seriesId",
            )
        }
    }

    companion object {
        const val MAX_SAVED_SEARCH_NAME_LENGTH: Int = 80
        private const val SQLITE_BIND_CHUNK_SIZE: Int = 500
        private const val MAX_DISMISSED_INBOX_KEYS: Int = 4_000
    }
}
