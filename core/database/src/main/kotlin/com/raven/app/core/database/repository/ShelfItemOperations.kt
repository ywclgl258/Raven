package com.raven.app.core.database.repository

import com.raven.app.core.database.Change
import com.raven.app.core.database.DatabaseTransactionRunner
import com.raven.app.core.database.Select
import com.raven.app.core.database.dao.ShelfDao
import com.raven.app.core.database.dao.ShelfItemDao
import com.raven.app.core.database.entity.ShelfItemEntity
import com.raven.app.core.database.mapper.toEntity
import com.raven.app.core.database.nativeRoom
import com.raven.app.core.database.read
import com.raven.app.core.database.write
import com.raven.app.core.database.writeBatch
import com.raven.app.core.model.Shelf
import com.raven.app.core.model.ShelfItem
import com.raven.app.core.model.SiteId

/**
 * Shelf item mutations (add, toggle, remove, completion, reorder) extracted from [ShelfRepository]
 * so the public repository stays a thin delegate.
 */
internal class ShelfItemOperations(
    private val shelfDao: ShelfDao? = null,
    private val shelfItemDao: ShelfItemDao? = null,
    private val transactionRunner: DatabaseTransactionRunner,
    private val clock: () -> Long,
    private val ensureWatchLater: suspend () -> Unit,
    private val nextModifiedAt: (Long) -> Long,
) {
    private suspend fun findShelf(id: String) =
        transactionRunner.read(Select.Shelf, id, native = { shelf(it) }) { checkNotNull(shelfDao).getById(id) }

    private suspend fun items(id: String) =
        transactionRunner.read(Select.ShelfItems, id, native = { shelfItems(it) }) { checkNotNull(shelfItemDao).getByShelf(id) }

    private suspend fun touch(id: String, updated: Long) {
        transactionRunner.write(Change.TouchShelf, id, updated) ?: checkNotNull(shelfDao).updateModifiedAt(id, updated)
    }

    suspend fun addItem(shelfId: String, item: ShelfItem): Boolean = addItems(shelfId, listOf(item)) > 0

    suspend fun addItems(shelfId: String, items: List<ShelfItem>): Int {
        if (items.isEmpty()) return 0
        require(items.all { it.mediaId.isNotBlank() }) { "ShelfItem.mediaId must not be blank" }
        return transactionRunner {
            if (shelfId == Shelf.WATCH_LATER_ID) ensureWatchLater()
            val shelf = requireNotNull(findShelf(shelfId)) { "Shelf not found: $shelfId" }
            val now = clock()
            val count = transactionRunner.nativeRoom?.writeBatch(
                Change.AddShelfItem, items.map { it.appendArguments(shelfId, now) },
            ) ?: appendWithDao(shelfId, items, now)
            if (count > 0) touch(shelfId, nextModifiedAt(shelf.modifiedAt))
            count
        }
    }

    private fun ShelfItem.appendArguments(shelf: String, now: Long): Array<Any?> = arrayOf(
        shelf, siteId.value, mediaId, url, kind.name, title, coverUrl, addedAt.takeIf { it > 0 } ?: now,
        completed, durationSeconds, pageCount, completionChangedAt,
    )

    private suspend fun appendWithDao(shelfId: String, items: List<ShelfItem>, now: Long): Int {
        val existing = if (items.size == 1) {
            val item = items.first()
            if (checkNotNull(shelfItemDao).getOne(shelfId, item.siteId.value, item.mediaId) != null) return 0
            emptySet()
        } else {
            checkNotNull(shelfItemDao).getByShelf(shelfId).mapTo(mutableSetOf()) { it.siteId to it.mediaId }
        }
        val next = (checkNotNull(shelfItemDao).getMaxPosition(shelfId) ?: -1) + 1
        val rows = items.distinctBy { it.siteId to it.mediaId }
            .filterNot { (it.siteId.value to it.mediaId) in existing }
            .mapIndexed { i, item ->
                item.copy(
                    shelfId = shelfId, position = next + i, addedAt = item.addedAt.takeIf { it > 0L } ?: now,
                ).toEntity()
            }
        if (rows.isNotEmpty()) checkNotNull(shelfItemDao).upsertAll(rows)
        return rows.size
    }

    suspend fun toggleItem(shelfId: String, item: ShelfItem): Boolean = transactionRunner {
        if (shelfId == Shelf.WATCH_LATER_ID) ensureWatchLater()
        val shelf = requireNotNull(findShelf(shelfId)) { "Shelf not found: $shelfId" }
        val now = clock()
        val added = transactionRunner.write(Change.ToggleShelfItem, *item.appendArguments(shelfId, now))
            ?: appendWithDao(shelfId, listOf(item), now).also {
                if (it == 0) checkNotNull(shelfItemDao).delete(shelfId, item.siteId.value, item.mediaId)
            }
        val updated = nextModifiedAt(shelf.modifiedAt)
        if (added > 0) touch(shelfId, updated) else resetCover(shelfId, item.siteId, item.mediaId, updated)
        added > 0
    }

    suspend fun removeItem(shelfId: String, siteId: SiteId, mediaId: String) {
        transactionRunner {
            val shelf = findShelf(shelfId) ?: return@transactionRunner
            transactionRunner.write(Change.DeleteShelfItem, shelfId, siteId.value, mediaId)
                ?: checkNotNull(shelfItemDao).delete(shelfId, siteId.value, mediaId)
            resetCover(shelfId, siteId, mediaId, nextModifiedAt(shelf.modifiedAt))
        }
    }

    private suspend fun resetCover(shelfId: String, siteId: SiteId, mediaId: String, updated: Long) {
        if (transactionRunner.write(Change.ResetShelfCover, shelfId, siteId.value, mediaId, updated) != null) return
        checkNotNull(shelfDao).clearCoverIfMatching(shelfId, "${siteId.value}:$mediaId", updated)
        checkNotNull(shelfDao).updateModifiedAt(shelfId, updated)
    }

    suspend fun setItemCompleted(
        shelfId: String,
        siteId: SiteId,
        mediaId: String,
        completed: Boolean,
    ) {
        transactionRunner {
            val shelf = findShelf(shelfId) ?: return@transactionRunner
            val changedAt = nextModifiedAt(shelf.modifiedAt)
            transactionRunner.write(Change.CompleteShelfItem, shelfId, siteId.value, mediaId, completed, changedAt)
                ?: checkNotNull(shelfItemDao).updateCompleted(shelfId, siteId.value, mediaId, completed, changedAt)
            touch(shelfId, changedAt)
        }
    }

    suspend fun moveItem(shelfId: String, siteId: SiteId, mediaId: String, delta: Int): Boolean =
        delta != 0 && reorder(shelfId, listOf(siteId to mediaId), delta)

    suspend fun reorderItems(shelfId: String, orderedKeys: List<Pair<SiteId, String>>) {
        reorder(shelfId, orderedKeys, 0)
    }

    private suspend fun reorder(shelfId: String, keys: List<Pair<SiteId, String>>, delta: Int): Boolean = transactionRunner {
        val shelf = findShelf(shelfId) ?: return@transactionRunner false
        val existing = items(shelfId)
        val plan = nativeRowOrder(
            existing, keys.map { it.first.value to it.second }, delta,
            key = { it.siteId to it.mediaId }, position = ShelfItemEntity::position,
        ) ?: fallbackPositions(existing, keys, delta)
        val changes = plan.changes ?: return@transactionRunner false
        transactionRunner.nativeRoom?.writeBatch(
            Change.PositionShelfItem, changes.map { (row, position) -> arrayOf<Any?>(shelfId, row.siteId, row.mediaId, position) },
        ) ?: changes.forEach { (row, position) ->
            checkNotNull(shelfItemDao).updatePosition(shelfId, row.siteId, row.mediaId, position)
        }
        touch(shelfId, nextModifiedAt(shelf.modifiedAt))
        true
    }

    private fun fallbackPositions(
        existing: List<ShelfItemEntity>,
        keys: List<Pair<SiteId, String>>,
        delta: Int,
    ): RowOrder<ShelfItemEntity> {
        val ordered = if (delta != 0) {
            val (site, id) = keys.single()
            val from = existing.indexOfFirst { it.siteId == site.value && it.mediaId == id }
            val to = from + delta
            if (from !in existing.indices || to !in existing.indices) return RowOrder(null)
            existing.toMutableList().apply { add(to, removeAt(from)) }
        } else {
            val remaining = existing.associateBy { SiteId(it.siteId) to it.mediaId }.toMutableMap()
            keys.mapNotNull { remaining.remove(it) } + remaining.values
        }
        return RowOrder(ordered.mapIndexedNotNull { index, row -> if (row.position == index) null else row to index })
    }
}
