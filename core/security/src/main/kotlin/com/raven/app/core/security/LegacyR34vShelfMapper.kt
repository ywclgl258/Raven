package com.raven.app.core.security

import com.raven.app.core.model.Shelf
import com.raven.app.core.model.ShelfItem
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteRegistry

/** Legacy shelf / shelf-item mapping preserving the watch-later shelf and per-entry order. */

internal fun mapLegacyShelves(
    rawShelves: List<LegacyShelf>,
    registry: SiteRegistry,
): Pair<List<Shelf>, List<ShelfItem>> {
    if (rawShelves.isEmpty() || rawShelves.count { it.id == Shelf.WATCH_LATER_ID } != 1) {
        throw BackupValidationException("旧版备份必须且仅包含一个 watch-later 片单")
    }
    val shelves = mutableListOf<Shelf>()
    val shelfItems = mutableListOf<ShelfItem>()
    for (shelf in rawShelves) {
        val normalizedCover = shelf.coverKey.takeIf { it.isNotBlank() }?.let(::legacyNormalizeEntryKey)
        shelves += Shelf(
            id = shelf.id,
            name = shelf.name,
            note = shelf.note,
            isPinned = shelf.pinned,
            isSystem = shelf.id == Shelf.WATCH_LATER_ID,
            coverCompositeKey = normalizedCover,
            createdAt = shelf.modifiedAt,
            modifiedAt = shelf.modifiedAt,
        )
        shelf.entries.forEachIndexed { index, entry ->
            val v = entry.video
            val sid = SiteId.of(v.site?.takeIf { it.isNotBlank() } ?: "r34v")
            val addedAt = entry.addedAt.takeIf { it > 0L } ?: entry.at
            shelfItems += ShelfItem(
                shelfId = shelf.id,
                siteId = sid,
                mediaId = v.id,
                url = legacyResolveUrl(sid, v.url, v.id, registry),
                kind = legacyMediaKind(sid, v.mediaKind, registry),
                title = v.title,
                coverUrl = v.thumb,
                position = index,
                addedAt = addedAt,
                completed = entry.completed,
                durationSeconds = legacyDurationSeconds(v.duration),
            )
        }
    }
    return shelves to shelfItems
}
