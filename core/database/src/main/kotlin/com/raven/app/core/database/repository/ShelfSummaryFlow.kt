package com.raven.app.core.database.repository

import com.raven.app.core.common.RustParsers
import com.raven.app.core.database.DatabaseTransactionRunner
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.Select
import com.raven.app.core.database.ShelfSummaryItem
import com.raven.app.core.database.dao.ShelfItemDao
import com.raven.app.core.database.domain.MAX_DATABASE_PACKET_BYTES
import com.raven.app.core.database.model.ShelfWithSummary
import com.raven.app.core.database.read
import com.raven.app.core.database.withLibraryVisibility
import com.raven.app.core.model.Shelf
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map

/**
 * Builds shelf summaries (counts + preview covers) extracted from [ShelfRepository].
 */
internal class ShelfSummaryFlow(
    private val transactionRunner: DatabaseTransactionRunner,
    private val observeShelves: () -> Flow<List<Shelf>>,
    private val shelfItemDao: ShelfItemDao? = null,
    private val privateLibrary: PrivateLibraryAccess?,
) {
    fun observeShelvesWithSummary(): Flow<List<ShelfWithSummary>> =
        combine(
            observeShelves(),
            transactionRunner.read(Select.ShelfSummaryItems, native = { summaryItems(it) }) {
                checkNotNull(shelfItemDao).observeAll().map { rows ->
                    rows.map { ShelfSummaryItem(it.shelfId, it.siteId, it.mediaId, it.coverUrl, it.completed) }
                }
            }.withLibraryVisibility(privateLibrary) { rows, policy ->
                if (policy == null) rows else rows.filter {
                    policy.allowsShelf(it.shelfId) && policy.allowsMedia(SiteId(it.siteId), it.mediaId)
                }
            },
            ::summarizeShelves,
        )
}

internal fun summarizeShelves(shelves: List<Shelf>, items: List<ShelfSummaryItem>): List<ShelfWithSummary> {
    if (shelves.isEmpty()) return emptyList()
    if (items.isEmpty()) return shelves.map { ShelfWithSummary(it, 0, 0) }
    if (8L + 8L * items.size > MAX_DATABASE_PACKET_BYTES) return summarizeOversizedShelves(shelves, items)
    return checkNotNull(RustParsers.request(502, {
        val byId = shelves.indices.associateBy { shelves[it].id }
        int(shelves.size)
        int(items.size)
        for (item in items) {
            val index = byId[item.shelfId]
            int(index ?: -1)
            val designated = index?.let { shelves[it].coverCompositeKey }
            val matches = designated != null && designated == "${item.siteId}:${item.mediaId}"
            int((if (item.completed) 1 else 0) + (if (item.coverUrl.isNotBlank()) 2 else 0) + (if (matches) 4 else 0))
        }
    }) {
        val result = arrayOfNulls<ShelfWithSummary>(shelves.size)
        while (hasRemaining()) {
            val index = int().also { require(it in shelves.indices && result[it] == null) }
            val shelf = shelves[index]
            val total = int().also { require(it in 1..items.size) }
            val completed = int().also { require(it in 0..total) }
            val covers = List(int().also { require(it in 0..minOf(3, total)) }) {
                val row = items[int().also { require(it in items.indices) }]
                require(row.shelfId == shelf.id && row.coverUrl.isNotBlank())
                row.coverUrl
            }
            result[index] = ShelfWithSummary(shelf, total, completed, covers)
        }
        shelves.mapIndexed { index, shelf -> result[index] ?: ShelfWithSummary(shelf, 0, 0) }
    }) { "Rust shelf summaries (op 502) unavailable" }
}

private fun summarizeOversizedShelves(shelves: List<Shelf>, items: List<ShelfSummaryItem>): List<ShelfWithSummary> {
    val groups = items.groupBy { it.shelfId }
    return shelves.map { shelf ->
        val rows = groups[shelf.id].orEmpty()
        val selected = shelf.coverCompositeKey?.let { key ->
            rows.firstOrNull { "${it.siteId}:${it.mediaId}" == key }?.coverUrl?.takeIf(String::isNotBlank)
        }
        val covers = if (selected != null) listOf(selected)
        else rows.asSequence().map { it.coverUrl }.filter(String::isNotBlank).take(3).toList()
        ShelfWithSummary(shelf, rows.size, rows.count { it.completed }, covers)
    }
}
