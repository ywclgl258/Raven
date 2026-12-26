package com.raven.app.core.database.domain

import com.raven.app.core.common.RustParsers
import com.raven.app.core.database.domain.BackupMerger.MAX_FAVORITES_PER_SITE
import com.raven.app.core.model.FavoriteItem
import com.raven.app.core.model.ImageFavorite
import com.raven.app.core.model.RavenBackupPayload
import com.raven.app.core.model.SiteId
import java.util.UUID

internal fun mergeFavorites(local: List<FavoriteItem>, incoming: List<FavoriteItem>): List<FavoriteItem> =
    mergeRecentBySite(
        local.filter { it.targetId.isNotBlank() },
        incoming.filter { it.targetId.isNotBlank() },
        MAX_FAVORITES_PER_SITE,
        FavoriteItem::siteId,
        FavoriteItem::compositeKey,
        FavoriteItem::addedAt,
    )

internal fun mergeImageFavorites(
    local: List<ImageFavorite>,
    incoming: List<ImageFavorite>,
): List<ImageFavorite> {
    fun valid(row: ImageFavorite) = row.mediaId.isNotBlank() && row.pageIndex >= 0
    val first = local.filter(::valid)
    val rows = first + incoming.filter(::valid)
    if (rows.isEmpty()) return emptyList()
    return checkNotNull(RustParsers.request(402, {
        val pages = BackupKeys<ImageFavoritePageKey>()
        val ids = BackupKeys<String>()
        val localPages = local.mapTo(HashSet(local.size), ImageFavorite::pageKey)
        int(RavenBackupPayload.MAX_IMAGE_FAVORITES)
        int(first.size)
        int(rows.size)
        rows.forEach { row ->
            val page = row.pageKey()
            int(pages[page])
            int(if (row.id.isBlank()) -1 else ids[row.id])
            long(row.addedAt)
            int(presentFields(row.mediaTitle, row.pageUrl, row.imageUrl))
            flag(page in localPages)
        }
    }) {
        buildList<ImageFavorite> {
            while (hasRemaining()) {
                val base = source(rows)
                val title = source(rows).mediaTitle
                val page = source(rows).pageUrl
                val image = source(rows).imageUrl
                val id = int().also { require(it == -1 || it in rows.indices) }
                add(
                    base.copy(
                        id = rows.getOrNull(id)?.id.orEmpty(),
                        pageIndex = base.pageIndex.coerceAtLeast(1),
                        mediaTitle = title,
                        pageUrl = page,
                        imageUrl = image,
                    ),
                )
            }
        }
    }) { "Rust image favorite merge (op 402) unavailable" }.assignImageIds()
}

private fun List<ImageFavorite>.assignImageIds(): List<ImageFavorite> {
    val usedIds = HashSet<String>(size)
    return map { favorite ->
        val safeId = favorite.id.uniqueBackupId(usedIds)
        if (safeId == favorite.id) favorite else favorite.copy(id = safeId)
    }
}

private data class ImageFavoritePageKey(val siteId: SiteId, val mediaId: String, val pageIndex: Int)

private fun ImageFavorite.pageKey() = ImageFavoritePageKey(siteId, mediaId, pageIndex.coerceAtLeast(1))

internal fun String.uniqueBackupId(usedIds: MutableSet<String>): String =
    takeIf { it.isNotBlank() && usedIds.add(it) }
        ?: UUID.randomUUID().toString().also(usedIds::add)

/** Preserve the allocated id on replay when the peer's id belongs to another local item. */
internal fun <T> resolveBackupIds(
    local: List<T>,
    key: (T) -> String,
    id: (T) -> String,
): (T) -> String {
    val owners = local.associate { id(it) to key(it) }
    val existing = local.associate { key(it) to id(it) }
    val used = mutableSetOf<String>()
    return { row ->
        val requested = id(row)
        val owner = owners[requested]
        val preferred = if (requested.isBlank() || (owner != null && owner != key(row))) {
            existing[key(row)].orEmpty()
        } else requested
        preferred.uniqueBackupId(used)
    }
}

internal fun Long.isNewerThan(previous: Long, preferOnTie: Boolean): Boolean =
    this > previous || (preferOnTie && this == previous)

internal fun minPositive(a: Long, b: Long): Long {
    if (a <= 0L) return b.coerceAtLeast(0L)
    return if (b > 0L) minOf(a, b) else a
}

/** Keeps local keys before filling the remaining slots with records from the merged union. */
internal fun <T, K> keepLocalFirst(
    merged: List<T>,
    local: List<T>,
    limit: Int,
    key: (T) -> K,
): List<T> {
    if (merged.size <= limit) return merged
    val localKeys = local.mapTo(HashSet(local.size), key)
    return checkNotNull(RustParsers.request(62, {
        int(limit)
        int(merged.size)
        merged.forEach { flag(key(it) in localKeys) }
    }) { indices(merged.size).map(merged::get) }) { "Rust local retention (op 62) unavailable" }
}
