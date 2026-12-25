package com.raven.app.core.database.repository

import com.raven.app.core.database.Change
import com.raven.app.core.database.DatabaseTransactionRunner
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.Select
import com.raven.app.core.database.dao.InboxDismissedDao
import com.raven.app.core.database.dao.LibraryQueryDao
import com.raven.app.core.database.dao.TagSubscriptionDao
import com.raven.app.core.database.dao.UpdateInboxDao
import com.raven.app.core.database.entity.TagSubscriptionEntity
import com.raven.app.core.database.filterLibraryMedia
import com.raven.app.core.database.mapper.toDomain
import com.raven.app.core.database.mapper.toEntity
import com.raven.app.core.database.nativeRoom
import com.raven.app.core.database.read
import com.raven.app.core.database.withLibraryVisibility
import com.raven.app.core.database.write
import com.raven.app.core.database.writeBatch
import com.raven.app.core.model.InboxSourceKind
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagSubscription
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

internal class SubscriptionTagStore(
    private val tagSubscriptionDao: TagSubscriptionDao? = null,
    private val updateInboxDao: UpdateInboxDao? = null,
    private val inboxDismissedDao: InboxDismissedDao?,
    private val transactionRunner: DatabaseTransactionRunner,
    private val clock: () -> Long,
    private val libraryQueryDao: LibraryQueryDao?,
    private val privateLibrary: PrivateLibraryAccess?,
) {
    fun observeAllSubscriptions(): Flow<List<TagSubscription>> =
        transactionRunner.read(Select.Subscriptions, native = { subscriptions(it) }) {
            checkNotNull(tagSubscriptionDao).observeAll()
        }.map { rows -> rows.map { it.toDomain() } }
            .filterLibraryMedia(privateLibrary, TagSubscription::siteId, { "" })

    fun observeSubscriptions(siteId: SiteId): Flow<List<TagSubscription>> =
        transactionRunner.read(Select.SiteSubscriptions, siteId.value, native = { subscriptions(it) }) {
            checkNotNull(tagSubscriptionDao).observeBySite(siteId.value)
        }.map { rows -> rows.map { it.toDomain() } }
            .filterLibraryMedia(privateLibrary, TagSubscription::siteId, { "" })

    fun observeIsSubscribed(
        siteId: SiteId,
        slug: String,
        scope: SearchScope = SearchScope.TAG,
    ): Flow<Boolean> =
        transactionRunner.read(Select.IsSubscribed, siteId.value, slug, scope.name, native = { subscribed(it) }) {
            checkNotNull(tagSubscriptionDao).observeExists(siteId.value, slug, scope)
        }.withLibraryVisibility(privateLibrary) { exists, policy ->
            exists && policy?.allowsSite(siteId) != false
        }

    private suspend fun find(site: String, slug: String, scope: SearchScope) =
        transactionRunner.read(Select.Subscription, site, slug, scope.name, native = { subscription(it) }) {
            checkNotNull(tagSubscriptionDao).getOne(site, slug, scope)
        }

    private suspend fun maxOrder(site: String) =
        transactionRunner.read(Select.MaxSubscription, site, native = { maxOrder(it) }) {
            checkNotNull(tagSubscriptionDao).getMaxSortOrder(site)
        }

    private suspend fun save(row: TagSubscriptionEntity) {
        transactionRunner.write(Change.SaveSubscription, *row.arguments()) ?: checkNotNull(tagSubscriptionDao).upsert(row)
    }

    suspend fun subscribe(subscription: TagSubscription): TagSubscription {
        val cleanSlug = subscription.slug.trim()
        require(cleanSlug.isNotEmpty()) { "TagSubscription.slug must not be blank" }
        return transactionRunner {
            val existing = find(subscription.siteId.value, cleanSlug, subscription.scope)
            val sortOrder = existing?.sortOrder
                ?: ((maxOrder(subscription.siteId.value) ?: -1) + 1)
            val prepared = subscription.copy(
                slug = cleanSlug,
                label = subscription.label.trim().ifBlank { existing?.label ?: cleanSlug },
                sortOrder = sortOrder,
                createdAt = existing?.createdAt
                    ?: subscription.createdAt.takeIf { it > 0L }
                    ?: clock(),
            )
            save(prepared.toEntity())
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
        transactionRunner.write(Change.DeleteSubscription, siteId.value, slug, scope.name)
            ?: checkNotNull(tagSubscriptionDao).delete(siteId.value, slug, scope)
        transactionRunner.removeSubscriptionInbox(
            updateInboxDao, inboxDismissedDao, InboxSourceKind.TAG_SUBSCRIPTION, "${siteId.value}:${scope.name}:$slug",
        )
    }

    /**
     * Toggles a tag subscription. Returns `true` if now subscribed, `false` if unsubscribed.
     */
    suspend fun toggleSubscription(subscription: TagSubscription): Boolean {
        val cleanSlug = subscription.slug.trim()
        require(cleanSlug.isNotEmpty()) { "TagSubscription.slug must not be blank" }
        return transactionRunner {
            val existing = find(subscription.siteId.value, cleanSlug, subscription.scope)
            if (existing != null) {
                deleteSubscription(subscription.siteId, cleanSlug, subscription.scope)
                false
            } else {
                val nextOrder = (maxOrder(subscription.siteId.value) ?: -1) + 1
                val prepared = subscription.copy(
                    slug = cleanSlug,
                    label = subscription.label.trim().ifBlank { cleanSlug },
                    sortOrder = nextOrder,
                    createdAt = subscription.createdAt.takeIf { it > 0L } ?: clock(),
                )
                save(prepared.toEntity())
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
        transactionRunner.write(Change.LabelSubscription, siteId.value, cleanSlug, scope.name, label)
            ?: checkNotNull(tagSubscriptionDao).updateLabel(siteId.value, cleanSlug, scope, label)
    }

    private suspend fun rows(siteId: SiteId) =
        transactionRunner.read(Select.SiteSubscriptions, siteId.value, native = { siteSubscriptions(it) }) {
            checkNotNull(tagSubscriptionDao).getBySite(siteId.value)
        }

    suspend fun moveSubscription(siteId: SiteId, fromIndex: Int, toIndex: Int): Boolean {
        if (fromIndex == toIndex) return false
        return transactionRunner {
            val current = rows(siteId)
            if (fromIndex !in current.indices || toIndex !in current.indices) return@transactionRunner false
            val moved = current[fromIndex]
            reorder(current, listOf(moved.slug to moved.scope), toIndex - fromIndex)
            true
        }
    }

    suspend fun reorderSubscriptions(siteId: SiteId, orderedKeys: List<Pair<String, SearchScope>>) {
        transactionRunner { reorder(rows(siteId), orderedKeys, 0) }
    }

    private suspend fun reorder(
        current: List<TagSubscriptionEntity>,
        keys: List<Pair<String, SearchScope>>,
        delta: Int,
    ) {
        val plan = nativeRowOrder(
            current, keys.map { it.first to it.second.name }, delta,
            key = { it.slug to it.scope.name }, position = TagSubscriptionEntity::sortOrder,
        )
        val changes = plan?.changes ?: run {
            val ordered = if (delta == 0) {
                val remaining = current.associateBy { it.slug to it.scope }.toMutableMap()
                keys.mapNotNull { remaining.remove(it) } + remaining.values
            } else {
                val index = current.indexOfFirst { (it.slug to it.scope) == keys.single() }
                current.toMutableList().apply { add(index + delta, removeAt(index)) }
            }
            ordered.mapIndexedNotNull { index, row -> if (row.sortOrder == index) null else row to index }
        }
        transactionRunner.nativeRoom?.writeBatch(
            Change.PositionSubscription,
            changes.map { (row, index) -> arrayOf<Any?>(row.siteId, row.slug, row.scope.name, index) },
        ) ?: changes.forEach { (row, index) ->
            checkNotNull(tagSubscriptionDao).updateSortOrder(row.siteId, row.slug, row.scope, index)
        }
    }

    suspend fun clearSubscriptions(siteId: SiteId) {
        transactionRunner.write(Change.DeleteSubscriptions, siteId.value) ?: checkNotNull(tagSubscriptionDao).deleteBySite(siteId.value)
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
        val written = transactionRunner.write(
            Change.UpdateSchedule, siteId.value, cleanSlug, scope.name, lastCheckedAt, avgUpdateIntervalMs, nextCheckAfterMs,
        )
        if (written != null) return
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
                val existing = checkNotNull(tagSubscriptionDao).getOne(siteId.value, cleanSlug, scope) ?: return@transactionRunner
                checkNotNull(tagSubscriptionDao).upsert(
                    existing.copy(
                        lastCheckedAt = lastCheckedAt,
                        avgUpdateIntervalMs = avgUpdateIntervalMs,
                        nextCheckAfterMs = nextCheckAfterMs,
                    ),
                )
            }
        }
    }
}
