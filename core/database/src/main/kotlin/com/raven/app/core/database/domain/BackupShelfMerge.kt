package com.raven.app.core.database.domain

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
    val mergedShelves = shelfIds.map { id ->
        val shelf = mergeShelf(id, localById[id], incomingById[id], now)
        if (shelf.coverCompositeKey?.isBlank() == true) shelf.copy(coverCompositeKey = null) else shelf
    }.sortedWith(shelfOrder)
    val boundedShelves = boundShelves(mergedShelves, localById.keys)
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

private fun mergeShelf(id: String, local: Shelf?, incoming: Shelf?, now: Long): Shelf {
    val isWatchLater = id == Shelf.WATCH_LATER_ID
    val available = local ?: incoming ?: return Shelf(
        id = Shelf.WATCH_LATER_ID,
        name = RavenDatabase.DEFAULT_WATCH_LATER_NAME,
        isSystem = true,
        createdAt = now,
        modifiedAt = now,
    )
    if (local == null || incoming == null) {
        return if (isWatchLater) available.copy(isSystem = true) else available
    }
    // A fresh install seeds watch-later with the install timestamp. Preserve imported customizations.
    val localIsPristineSeed = isWatchLater && local.note.isBlank() && local.coverCompositeKey.isNullOrBlank() &&
        !local.isPinned && local.name == RavenDatabase.DEFAULT_WATCH_LATER_NAME
    val winner = if (localIsPristineSeed || incoming.modifiedAt > local.modifiedAt) incoming else local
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
    val merged = (local.asSequence() + incoming.asSequence())
        .filter { it.id.isNotBlank() }
        .associateBy { it.id }
        .values.sortedWith(compareByDescending<SmartShelf> { it.isPinned }.thenByDescending { it.createdAt })
    return keepLocalFirst(merged, local, RavenBackupPayload.MAX_SMART_SHELVES) { it.id }
}
