package com.raven.app.core.database.domain

import com.raven.app.core.common.RustParsers
import com.raven.app.core.database.RavenDatabase
import com.raven.app.core.model.RavenBackupPayload
import com.raven.app.core.model.Shelf
import com.raven.app.core.model.ShelfItem
import com.raven.app.core.model.SmartShelf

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
    val limit = RavenBackupPayload.MAX_SHELVES
    val required = if (Shelf.WATCH_LATER_ID in localById) localById.size else localById.size + 1
    require(required <= limit) {
        "本地片单和“稍后看”总数超过备份上限（$limit 个），无法合并备份"
    }
    val newHidden = incomingById.values.count { it.isHidden && it.id !in localById && it.id != Shelf.WATCH_LATER_ID }
    require(required + newHidden <= limit) {
        "合并后无法保留所有私密片单，片单数量上限为 $limit 个"
    }
    val boundedShelves = nativeShelves(localById, incomingById, now)
    val retained = boundedShelves.associateBy { it.id }
    val localByShelf = localItems.filter { it.shelfId in retained && it.mediaId.isNotBlank() }.groupBy { it.shelfId }
    val incomingByShelf = incomingItems.filter { it.shelfId in retained && it.mediaId.isNotBlank() }.groupBy { it.shelfId }

    val items = shelfIds.filter { it in retained }.flatMap { id ->
        mergeShelfItems(
            local = localByShelf[id].orEmpty(),
            incoming = incomingByShelf[id].orEmpty(),
            hidden = retained.getValue(id).isHidden,
            localShelfModifiedAt = localById[id]?.modifiedAt ?: 0L,
            incomingShelfModifiedAt = incomingById[id]?.modifiedAt ?: 0L,
        )
    }
    return retainValidShelfCovers(boundedShelves, items) to items
}

private fun nativeShelves(local: Map<String, Shelf>, incoming: Map<String, Shelf>, now: Long): List<Shelf> {
    val rows = buildList<Shelf> {
        addAll(local.values)
        addAll(incoming.values)
        if (Shelf.WATCH_LATER_ID !in local && Shelf.WATCH_LATER_ID !in incoming) add(defaultWatchLater(now))
    }
    return checkNotNull(RustParsers.request(405, {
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
        buildList<Shelf> {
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
    }) { "Rust shelf merge (op 405) unavailable" }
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

private fun mergeShelfItems(
    local: List<ShelfItem>,
    incoming: List<ShelfItem>,
    hidden: Boolean,
    localShelfModifiedAt: Long,
    incomingShelfModifiedAt: Long,
): List<ShelfItem> {
    val rows = local + incoming
    if (rows.isEmpty()) return emptyList()
    val limit = RavenBackupPayload.MAX_ITEMS_PER_SHELF
    fun checkCapacity(count: Int) {
        require(!hidden || count <= limit) { "合并后私密片单的作品数量超过上限（$limit 条），无法保留全部私密作品" }
    }
    // Three header ints, two shelf timestamps and an optional completion timestamp per item.
    val packetBytes = 28L + 24L * rows.size + 8L * rows.count { it.completionChangedAt != null }
    if (packetBytes <= MAX_DATABASE_PACKET_BYTES) {
        return checkNotNull(RustParsers.request(65, {
            val keys = BackupKeys<String>()
            int(limit)
            int(local.size)
            int(rows.size)
            long(localShelfModifiedAt)
            long(incomingShelfModifiedAt)
            rows.forEach { item ->
                val key = keys[item.compositeKey]
                checkCapacity(key + 1)
                int(key)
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
        }) { "Rust shelf item merge (op 65) unavailable" }
    }
    val localByKey = local.byOrderedKey()
    val incomingByKey = incoming.byOrderedKey()
    val keys = localByKey.keys + incomingByKey.keys
    checkCapacity(keys.size)
    return keys.asSequence()
        .take(limit)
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
    val first = local.filter { it.id.isNotBlank() }
    val rows = first + incoming.filter { it.id.isNotBlank() }
    if (rows.isEmpty()) return emptyList()
    return checkNotNull(RustParsers.request(404, {
        val keys = BackupKeys<String>()
        int(RavenBackupPayload.MAX_SMART_SHELVES)
        int(first.size)
        int(rows.size)
        rows.forEach { row ->
            int(keys[row.id])
            long(row.createdAt)
            flag(row.isPinned)
        }
    }) { indices(rows.size).map(rows::get) }) { "Rust smart shelf merge (op 404) unavailable" }
}
