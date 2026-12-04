package com.raven.app.core.database.domain

import com.raven.app.core.database.domain.BackupMerger.MAX_FAVORITES_PER_SITE
import com.raven.app.core.model.FavoriteItem
import com.raven.app.core.model.ImageFavorite
import com.raven.app.core.model.RavenBackupPayload
import com.raven.app.core.model.SiteId
import java.util.UUID

internal fun mergeFavorites(local: List<FavoriteItem>, incoming: List<FavoriteItem>): List<FavoriteItem> {
    val byKey = linkedMapOf<String, FavoriteItem>()
    fun accept(entry: FavoriteItem, preferOnTie: Boolean) {
        if (entry.targetId.isBlank()) return
        val prev = byKey[entry.compositeKey]
        if (prev == null || entry.addedAt.isNewerThan(prev.addedAt, preferOnTie)) {
            byKey[entry.compositeKey] = entry
        }
    }
    local.forEach { accept(it, preferOnTie = false) }
    incoming.forEach { accept(it, preferOnTie = true) }
    return byKey.values
        .groupBy { it.siteId }
        .values
        .flatMap { siteList -> siteList.sortedByDescending { it.addedAt }.take(MAX_FAVORITES_PER_SITE) }
        .sortedByDescending { it.addedAt }
}

internal fun mergeImageFavorites(
    local: List<ImageFavorite>,
    incoming: List<ImageFavorite>,
): List<ImageFavorite> {
    val byPage = linkedMapOf<ImageFavoritePageKey, ImageFavorite>()
    val localIds = HashSet<String>(local.size)

    fun accept(favorite: ImageFavorite, preferOnTie: Boolean) {
        if (favorite.mediaId.isBlank() || favorite.pageIndex < 0) return
        val key = favorite.pageKey()
        val id = favorite.id.takeUnless(localIds::contains).orEmpty()
        val normalized = if (key.pageIndex == favorite.pageIndex && id == favorite.id) {
            favorite
        } else {
            favorite.copy(id = id, pageIndex = key.pageIndex)
        }
        val previous = byPage[key]
        if (previous == null) {
            byPage[key] = normalized
            return
        }
        val preferNew = normalized.addedAt.isNewerThan(previous.addedAt, preferOnTie)
        val winner = if (preferNew) normalized else previous
        val other = if (preferNew) previous else normalized
        byPage[key] = winner.copy(
            id = if (previous.id in localIds) previous.id else winner.id,
            mediaTitle = winner.mediaTitle.ifBlank { other.mediaTitle },
            pageUrl = winner.pageUrl.ifBlank { other.pageUrl },
            imageUrl = winner.imageUrl.ifBlank { other.imageUrl },
        )
    }

    local.forEach { accept(it, preferOnTie = false) }
    byPage.values.forEach { if (it.id.isNotBlank()) localIds.add(it.id) }
    incoming.forEach { accept(it, preferOnTie = true) }

    val retained = keepLocalFirst(
        merged = byPage.values.sortedByDescending(ImageFavorite::addedAt),
        local = local,
        limit = RavenBackupPayload.MAX_IMAGE_FAVORITES,
        key = ImageFavorite::pageKey,
    )
    val usedIds = HashSet<String>(retained.size)
    return retained.map { favorite ->
        val safeId = favorite.id.uniqueBackupId(usedIds)
        if (safeId == favorite.id) favorite else favorite.copy(id = safeId)
    }
}

private data class ImageFavoritePageKey(val siteId: SiteId, val mediaId: String, val pageIndex: Int)

private fun ImageFavorite.pageKey() = ImageFavoritePageKey(siteId, mediaId, pageIndex.coerceAtLeast(1))

internal fun String.uniqueBackupId(usedIds: MutableSet<String>): String =
    takeIf { it.isNotBlank() && usedIds.add(it) }
        ?: UUID.randomUUID().toString().also(usedIds::add)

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
    val keptLocal = merged.filter { key(it) in localKeys }
    if (keptLocal.size >= limit) return keptLocal.take(limit)
    val keptIncoming = merged.asSequence().filter { key(it) !in localKeys }.take(limit - keptLocal.size)
    return keptLocal + keptIncoming
}
