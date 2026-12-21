package com.raven.app.core.database.domain

import com.raven.app.core.common.RustParsers
import com.raven.app.core.database.RavenDatabase
import com.raven.app.core.model.RavenBackupPayload
import com.raven.app.core.model.Shelf
import com.raven.app.core.model.ShelfItem
import com.raven.app.core.model.SmartShelf

private val shelfOrder = compareByDescending<Shelf> { it.isPinned }.thenByDescending { it.modifiedAt }
private val shelfItemOrder = compareBy<ShelfItem> { it.position }.thenBy { it.addedAt }

internal fun mergeShelvesAndItems(
    localShelves: List<Shelf>,
    localItems: List<ShelfItem>,
    incomingShelves: List<Shelf>,
    incomingItems: List<ShelfItem>,
    now: Long,
): Pair<List<Shelf>, List<ShelfItem>> {
    val localById = localShelves.filter { it.id.isNotBlank() }.associateBy { it.id }
    val incomingById = incomingShelves.filter { it.id.isNotBlank() }.associateBy { it.id }
    val shelfIds = localById.keys + incomingById.keys + Shelf.WATCH_LATER_ID
    val boundedShelves = nativeShelves(localById, incomingById, now) ?: run {
        val mergedShelves = shelfIds.map { id ->
            val shelf = mergeShelf(id, localById[id], incomingById[id], now)
            if (shelf.coverCompositeKey?.isBlank() == true) shelf.copy(coverCompositeKey = null) else shelf
        }.sortedWith(shelfOrder)
        boundShelves(mergedShelves, localById.keys)
    }
    val retainedIds = boundedShelves.mapTo(HashSet(boundedShelves.size)) { it.id }
    val localByShelf = localItems.filter { it.shelfId in retainedIds && it.mediaId.isNotBlank() }.groupBy { it.shelfId }
    val incomingByShelf = incomingItems.filter { it.shelfId in retainedIds && it.mediaId.isNotBlank() }.groupBy { it.shelfId }

    val items = shelfIds.filter { it in retainedIds }.flatMap { id ->
        mergeShelfItems(
            local = localByShelf[id].orEmpty(),
            incoming = incomingByShelf[id].orEmpty(),
            localShelfModifiedAt = localById[id]?.modifiedAt ?: 0L,
            incomingShelfModifiedAt = incomingById[id]?.modifiedAt ?: 0L,
        )
    }
    return retainValidShelfCovers(boundedShelves, items) to items
}

private fun nativeShelves(local: Map<String, Shelf>, incoming: Map<String, Shelf>, now: Long): List<Shelf>? {
    if (!RustParsers.available) return null
    val rows = buildList {
        addAll(local.values)
        addAll(incoming.values)
        if (Shelf.WATCH_LATER_ID !in local && Shelf.WATCH_LATER_ID !in incoming) add(defaultWatchLater(now))
    }
    return RustParsers.request(405, {
        val keys = BackupKeys<String>()
        int(RavenBackupPayload.MAX_SHELVES)
        int(local.size)
        int(rows.size)
        rows.forEach { shelf ->
            int(keys[shelf.id])
            flag(shelf.id == Shelf.WATCH_LATER_ID)
            flag(shelf.isPristineWatchLater())
            flag(shelf.isPinned)
            flag(shelf.isSystem)
            flag(shelf.isHidden)
            long(shelf.createdAt)
            long(shelf.modifiedAt)
        }
    }) {
        buildList {
            while (hasRemaining()) {
                val winner = source(rows)
                val collided = flag()
                add(
                    winner.copy(
                        name = if (collided) winner.name.ifBlank { RavenDatabase.DEFAULT_WATCH_LATER_NAME } else winner.name,
                        coverCompositeKey = winner.coverCompositeKey?.takeIf(String::isNotBlank),
                        isSystem = flag(),
                        isHidden = flag(),
                        createdAt = long(),
                        modifiedAt = long(),
                    ),
                )
            }
        }
    }
}

private fun defaultWatchLater(now: Long) = Shelf(
    id = Shelf.WATCH_LATER_ID,
    name = RavenDatabase.DEFAULT_WATCH_LATER_NAME,
    isSystem = true,
    createdAt = now,
    modifiedAt = now,
)

// A fresh install seeds watch-later with the install timestamp. Preserve imported customizations.
private fun Shelf.isPristineWatchLater() = id == Shelf.WATCH_LATER_ID && note.isBlank() &&
    coverCompositeKey.isNullOrBlank() && !isPinned && name == RavenDatabase.DEFAULT_WATCH_LATER_NAME

private fun mergeShelf(id: String, local: Shelf?, incoming: Shelf?, now: Long): Shelf {
    val isWatchLater = id == Shelf.WATCH_LATER_ID
    val available = local ?: incoming ?: return defaultWatchLater(now)
    if (local == null || incoming == null) {
        return if (isWatchLater) available.copy(isSystem = true) else available
    }
    val winner = if (local.isPristineWatchLater() || incoming.modifiedAt > local.modifiedAt) incoming else local
    return winner.copy(
        name = winner.name.ifBlank { RavenDatabase.DEFAULT_WATCH_LATER_NAME },
        isSystem = isWatchLater || local.isSystem || incoming.isSystem,
        isHidden = local.isHidden || incoming.isHidden,
        createdAt = minPositive(local.createdAt, incoming.createdAt),
        modifiedAt = maxOf(local.modifiedAt, incoming.modifiedAt),
    )
}

/** Reserves space for existing local shelves and the system watch-later shelf. */
private fun boundShelves(shelves: List<Shelf>, localShelfIds: Set<String>): List<Shelf> {
    val limit = RavenBackupPayload.MAX_SHELVES
    if (shelves.size <= limit) return shelves
    val (required, incoming) = shelves.partition { it.id in localShelfIds || it.id == Shelf.WATCH_LATER_ID }
    require(required.size <= limit) {
        "本地片单和“稍后看”总数超过备份上限（$limit 个），无法合并备份"
    }
    return (required + incoming.take(limit - required.size)).sortedWith(shelfOrder)
}

private fun mergeShelfItems(
    local: List<ShelfItem>,
    incoming: List<ShelfItem>,
    localShelfModifiedAt: Long,
    incomingShelfModifiedAt: Long,
): List<ShelfItem> {
    if (RustParsers.available && (local.isNotEmpty() || incoming.isNotEmpty())) {
        val rows = local + incoming
        RustParsers.request(65, {
            val keys = BackupKeys<String>()
            int(RavenBackupPayload.MAX_ITEMS_PER_SHELF)
            int(local.size)
            int(rows.size)
            long(localShelfModifiedAt)
            long(incomingShelfModifiedAt)
            rows.forEach { item ->
                int(keys[item.compositeKey])
                int(item.position)
                long(item.addedAt)
                flag(item.completed)
                optionalTimestamp(item.completionChangedAt)
            }
        }) {
            buildList<ShelfItem> {
                while (hasRemaining()) {
                    val winner = source(rows)
                    val otherIndex = int()
                    require(otherIndex == -1 || otherIndex in rows.indices)
                    val other = rows.getOrNull(otherIndex)
                    val addedAt = long()
                    val completed = flag()
                    val changedAt = optionalTimestamp()
                    add(
                        winner.copy(
                            position = size,
                            addedAt = addedAt,
                            completed = completed,
                            completionChangedAt = changedAt,
                            coverUrl = if (other == null) winner.coverUrl else winner.coverUrl.ifBlank { other.coverUrl },
                            durationSeconds = winner.durationSeconds ?: other?.durationSeconds,
                            pageCount = winner.pageCount ?: other?.pageCount,
                        ),
                    )
                }
            }
        }?.let { return it }
    }
    val localByKey = local.byOrderedKey()
    val incomingByKey = incoming.byOrderedKey()
    return (localByKey.keys + incomingByKey.keys).asSequence()
        .take(RavenBackupPayload.MAX_ITEMS_PER_SHELF)
        .mapIndexed { position, key ->
            val localItem = localByKey[key]
            val incomingItem = incomingByKey[key]
            val resolved = when {
                localItem == null -> incomingByKey.getValue(key)
                incomingItem == null -> localItem
                else -> mergeCollidingShelfItem(localItem, incomingItem, localShelfModifiedAt, incomingShelfModifiedAt)
            }
            resolved.copy(position = position)
        }.toList()
}

private fun List<ShelfItem>.byOrderedKey(): Map<String, ShelfItem> {
    val byKey = linkedMapOf<String, ShelfItem>()
    for (item in sortedWith(shelfItemOrder)) byKey.putIfAbsent(item.compositeKey, item)
    return byKey
}

private fun mergeCollidingShelfItem(
    localItem: ShelfItem,
    incomingItem: ShelfItem,
    localShelfModifiedAt: Long,
    incomingShelfModifiedAt: Long,
): ShelfItem {
    val shelfRecency = incomingShelfModifiedAt.compareTo(localShelfModifiedAt)
    val itemRecency = if (shelfRecency != 0) shelfRecency else incomingItem.addedAt.compareTo(localItem.addedAt)
    val latestState = when {
        itemRecency > 0 -> incomingItem
        itemRecency < 0 -> localItem
        else -> incomingItem.copy(completed = localItem.completed || incomingItem.completed)
    }
    val explicitCompletion = listOf(localItem, incomingItem)
        .maxWithOrNull(compareBy { it.completionChangedAt })
        ?.takeIf { it.completionChangedAt != null }
    return latestState.copy(
        completed = explicitCompletion?.completed ?: latestState.completed,
        completionChangedAt = explicitCompletion?.completionChangedAt,
        addedAt = minPositive(localItem.addedAt, incomingItem.addedAt),
        coverUrl = latestState.coverUrl.ifBlank { localItem.coverUrl.ifBlank { incomingItem.coverUrl } },
        durationSeconds = latestState.durationSeconds ?: localItem.durationSeconds ?: incomingItem.durationSeconds,
        pageCount = latestState.pageCount ?: localItem.pageCount ?: incomingItem.pageCount,
    )
}

internal fun retainValidShelfCovers(shelves: List<Shelf>, items: List<ShelfItem>): List<Shelf> {
    val retainedItemKeys = items
        .groupBy { it.shelfId }
        .mapValues { (_, items) -> items.mapTo(HashSet(items.size)) { it.compositeKey } }
    return shelves.map { shelf ->
        val cover = shelf.coverCompositeKey
        if (cover.isNullOrBlank() || cover in retainedItemKeys[shelf.id].orEmpty()) {
            shelf
        } else {
            shelf.copy(coverCompositeKey = null)
        }
    }
}

internal fun mergeSmartShelves(local: List<SmartShelf>, incoming: List<SmartShelf>): List<SmartShelf> {
    if (RustParsers.available && (local.isNotEmpty() || incoming.isNotEmpty())) {
        val first = local.filter { it.id.isNotBlank() }
        val rows = first + incoming.filter { it.id.isNotBlank() }
        RustParsers.request(404, {
            val keys = BackupKeys<String>()
            int(RavenBackupPayload.MAX_SMART_SHELVES)
            int(first.size)
            int(rows.size)
            rows.forEach { row ->
                int(keys[row.id])
                long(row.createdAt)
                flag(row.isPinned)
            }
        }) { indices(rows.size).map(rows::get) }?.let { return it }
    }
    val merged = (local.asSequence() + incoming.asSequence())
        .filter { it.id.isNotBlank() }
        .associateBy { it.id }
        .values.sortedWith(compareByDescending<SmartShelf> { it.isPinned }.thenByDescending { it.createdAt })
    return keepLocalFirst(merged, local, RavenBackupPayload.MAX_SMART_SHELVES) { it.id }
}
