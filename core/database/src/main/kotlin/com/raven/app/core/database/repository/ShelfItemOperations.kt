package com.raven.app.core.database.repository

import com.raven.app.core.database.DatabaseTransactionRunner
import com.raven.app.core.database.dao.ShelfDao
import com.raven.app.core.database.dao.ShelfItemDao
import com.raven.app.core.database.mapper.toEntity
import com.raven.app.core.model.Shelf
import com.raven.app.core.model.ShelfItem
import com.raven.app.core.model.SiteId

/**
 * Shelf item mutations (add, toggle, remove, completion, reorder) extracted from [ShelfRepository]
 * so the public repository stays a thin delegate.
 */
internal class ShelfItemOperations(
    private val shelfDao: ShelfDao,
    private val shelfItemDao: ShelfItemDao,
    private val transactionRunner: DatabaseTransactionRunner,
    private val clock: () -> Long,
    private val ensureWatchLater: suspend () -> Unit,
    private val nextModifiedAt: (Long) -> Long,
) {
    suspend fun addItem(shelfId: String, item: ShelfItem): Boolean {
        require(item.mediaId.isNotBlank()) { "ShelfItem.mediaId must not be blank" }
        return transactionRunner {
            if (shelfId == Shelf.WATCH_LATER_ID) ensureWatchLater()
            val shelf = requireNotNull(shelfDao.getById(shelfId)) { "Shelf not found: $shelfId" }
            val existing = shelfItemDao.getOne(shelfId, item.siteId.value, item.mediaId)
            if (existing != null) return@transactionRunner false

            val nextPos = (shelfItemDao.getMaxPosition(shelfId) ?: -1) + 1
            val now = clock()
            val prepared = item.copy(
                shelfId = shelfId,
                position = nextPos,
                addedAt = item.addedAt.takeIf { it > 0L } ?: now,
            )
            shelfItemDao.upsert(prepared.toEntity())
            shelfDao.updateModifiedAt(shelfId, nextModifiedAt(shelf.modifiedAt))
            true
        }
    }

    suspend fun addItems(shelfId: String, items: List<ShelfItem>): Int {
        if (items.isEmpty()) return 0
        require(items.all { it.mediaId.isNotBlank() }) { "ShelfItem.mediaId must not be blank" }
        return transactionRunner {
            if (shelfId == Shelf.WATCH_LATER_ID) ensureWatchLater()
            val shelf = requireNotNull(shelfDao.getById(shelfId)) { "Shelf not found: $shelfId" }
            val existingKeys = shelfItemDao.getByShelf(shelfId)
                .mapTo(mutableSetOf()) { "${it.siteId}:${it.mediaId}" }
            var nextPos = (shelfItemDao.getMaxPosition(shelfId) ?: -1) + 1
            val now = clock()
            val toInsert = buildList {
                for (item in items) {
                    if (existingKeys.add(item.compositeKey)) {
                        add(
                            item.copy(
                                shelfId = shelfId,
                                position = nextPos++,
                                addedAt = item.addedAt.takeIf { it > 0L } ?: now,
                            ).toEntity(),
                        )
                    }
                }
            }
            if (toInsert.isNotEmpty()) {
                shelfItemDao.upsertAll(toInsert)
                shelfDao.updateModifiedAt(shelfId, nextModifiedAt(shelf.modifiedAt))
            }
            toInsert.size
        }
    }

    suspend fun toggleItem(shelfId: String, item: ShelfItem): Boolean = transactionRunner {
        if (shelfId == Shelf.WATCH_LATER_ID) ensureWatchLater()
        val existing = shelfItemDao.getOne(shelfId, item.siteId.value, item.mediaId)
        if (existing != null) {
            removeItemInternal(shelfId, item.siteId, item.mediaId)
            false
        } else {
            val shelf = requireNotNull(shelfDao.getById(shelfId)) { "Shelf not found: $shelfId" }
            val nextPos = (shelfItemDao.getMaxPosition(shelfId) ?: -1) + 1
            val now = clock()
            shelfItemDao.upsert(
                item.copy(
                    shelfId = shelfId,
                    position = nextPos,
                    addedAt = item.addedAt.takeIf { it > 0L } ?: now,
                ).toEntity(),
            )
            shelfDao.updateModifiedAt(shelfId, nextModifiedAt(shelf.modifiedAt))
            true
        }
    }

    suspend fun removeItem(shelfId: String, siteId: SiteId, mediaId: String) {
        transactionRunner {
            removeItemInternal(shelfId, siteId, mediaId)
        }
    }

    private suspend fun removeItemInternal(shelfId: String, siteId: SiteId, mediaId: String) {
        val shelf = shelfDao.getById(shelfId) ?: return
        shelfItemDao.delete(shelfId, siteId.value, mediaId)
        val bumped = nextModifiedAt(shelf.modifiedAt)
        shelfDao.clearCoverIfMatching(shelfId, "${siteId.value}:$mediaId", bumped)
        shelfDao.updateModifiedAt(shelfId, bumped)
    }

    suspend fun setItemCompleted(
        shelfId: String,
        siteId: SiteId,
        mediaId: String,
        completed: Boolean,
    ) {
        transactionRunner {
            val shelf = shelfDao.getById(shelfId) ?: return@transactionRunner
            val changedAt = nextModifiedAt(shelf.modifiedAt)
            shelfItemDao.updateCompleted(shelfId, siteId.value, mediaId, completed, changedAt)
            shelfDao.updateModifiedAt(shelfId, changedAt)
        }
    }

    suspend fun moveItem(
        shelfId: String,
        siteId: SiteId,
        mediaId: String,
        delta: Int,
    ): Boolean {
        if (delta == 0) return false
        return transactionRunner {
            val shelf = shelfDao.getById(shelfId) ?: return@transactionRunner false
            val items = shelfItemDao.getByShelf(shelfId).toMutableList()
            val from = items.indexOfFirst { it.siteId == siteId.value && it.mediaId == mediaId }
            val to = from + delta
            if (from !in items.indices || to !in items.indices) return@transactionRunner false
            val moved = items.removeAt(from)
            items.add(to, moved)
            items.forEachIndexed { index, entity ->
                if (entity.position != index) {
                    shelfItemDao.updatePosition(shelfId, entity.siteId, entity.mediaId, index)
                }
            }
            shelfDao.updateModifiedAt(shelfId, nextModifiedAt(shelf.modifiedAt))
            true
        }
    }

    suspend fun reorderItems(
        shelfId: String,
        orderedKeys: List<Pair<SiteId, String>>,
    ) {
        transactionRunner {
            val shelf = shelfDao.getById(shelfId) ?: return@transactionRunner
            val existing = shelfItemDao.getByShelf(shelfId)
            val byKey = existing.associateBy { SiteId(it.siteId) to it.mediaId }
            val ordered = buildList {
                val seen = mutableSetOf<Pair<SiteId, String>>()
                for (key in orderedKeys) {
                    val entity = byKey[key]
                    if (entity != null && seen.add(key)) add(entity)
                }
                for (entity in existing) {
                    val key = SiteId(entity.siteId) to entity.mediaId
                    if (seen.add(key)) add(entity)
                }
            }
            ordered.forEachIndexed { index, entity ->
                if (entity.position != index) {
                    shelfItemDao.updatePosition(shelfId, entity.siteId, entity.mediaId, index)
                }
            }
            shelfDao.updateModifiedAt(shelfId, nextModifiedAt(shelf.modifiedAt))
        }
    }
}
