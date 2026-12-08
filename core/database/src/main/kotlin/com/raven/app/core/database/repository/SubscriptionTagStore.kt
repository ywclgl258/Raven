package com.raven.app.core.database.repository

import com.raven.app.core.database.DatabaseTransactionRunner
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.dao.InboxDismissedDao
import com.raven.app.core.database.dao.LibraryQueryDao
import com.raven.app.core.database.dao.TagSubscriptionDao
import com.raven.app.core.database.dao.UpdateInboxDao
import com.raven.app.core.database.filterLibraryMedia
import com.raven.app.core.database.mapper.toDomain
import com.raven.app.core.database.mapper.toEntity
import com.raven.app.core.database.withLibraryVisibility
import com.raven.app.core.model.InboxSourceKind
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagSubscription
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

internal class SubscriptionTagStore(
    private val tagSubscriptionDao: TagSubscriptionDao,
    private val updateInboxDao: UpdateInboxDao,
    private val inboxDismissedDao: InboxDismissedDao?,
    private val transactionRunner: DatabaseTransactionRunner,
    private val clock: () -> Long,
    private val libraryQueryDao: LibraryQueryDao?,
    private val privateLibrary: PrivateLibraryAccess?,
) {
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
}
