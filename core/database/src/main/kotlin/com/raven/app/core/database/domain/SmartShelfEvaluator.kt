package com.raven.app.core.database.domain

import com.raven.app.core.database.mapper.sanitized
import com.raven.app.core.database.model.SmartShelfEntry
import com.raven.app.core.database.model.SmartShelfOverview
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.FavoriteItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.ReadingProgress
import com.raven.app.core.model.ShelfItem
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SmartShelf
import com.raven.app.core.model.SmartShelfRule
import com.raven.app.core.model.TagRef
import com.raven.app.core.model.WatchProgress
import com.raven.app.core.model.workId
import com.raven.app.core.model.workTitle

/**
 * Pure dynamic catalog builder and rule evaluator for [SmartShelf].
 *
 * Synthesizes a cross-source catalog from shelf items, media favorites, watch/reading progress,
 * and download state, and evaluates:
 * - [SmartShelfRule.UNFINISHED]: started and not completed
 * - [SmartShelfRule.OFFLINE_UNSEEN]: offline ready (`DownloadStatus.COMPLETED` or `SiteId.LOCAL`) and not started
 * - [SmartShelfRule.RECENT]: added within the last 30 days
 */
object SmartShelfEvaluator {
    const val RECENT_WINDOW_MS: Long = 30L * DAY_MS
    const val MAX_RESULTS: Int = 500

    fun buildCatalog(
        watchProgress: List<WatchProgress>,
        readingProgress: List<ReadingProgress>,
        favorites: List<FavoriteItem>,
        shelfItems: List<ShelfItem>,
        downloads: List<DownloadItem>,
        cachedTags: Map<String, List<TagRef>> = emptyMap(),
    ): List<SmartShelfEntry> {
        val works = readingProgress.readingHistoryByWork()
        return rustCatalog(watchProgress, works, favorites, shelfItems, downloads, cachedTags)
            ?: kotlinCatalog(watchProgress, works, favorites, shelfItems, downloads, cachedTags)
    }

    /** Keep the complete input if a catalog cannot be represented by the bounded JNI frame. */
    internal fun kotlinCatalog(
        watchProgress: List<WatchProgress>,
        works: List<ReadingProgress>,
        favorites: List<FavoriteItem>,
        shelfItems: List<ShelfItem>,
        downloads: List<DownloadItem>,
        cachedTags: Map<String, List<TagRef>>,
    ): List<SmartShelfEntry> {
        val entries = linkedMapOf<String, SmartShelfEntry>()

        fun upsertSeed(
            siteId: SiteId,
            mediaId: String,
            url: String,
            title: String,
            coverUrl: String,
            kind: MediaKind,
            addedAt: Long,
        ): SmartShelfEntry {
            val key = "${siteId.value}:$mediaId"
            val existing = entries[key]
            val merged = if (existing == null) {
                SmartShelfEntry(
                    siteId = siteId,
                    mediaId = mediaId,
                    url = url,
                    title = title,
                    coverUrl = coverUrl,
                    kind = kind,
                    lastActivityAt = addedAt,
                    addedAt = addedAt,
                    isOffline = siteId.isLocal,
                    tags = cachedTags[key].orEmpty(),
                )
            } else {
                existing.copy(
                    url = existing.url.ifBlank { url },
                    title = existing.title.ifBlank { title },
                    coverUrl = existing.coverUrl.ifBlank { coverUrl },
                    lastActivityAt = maxOf(existing.lastActivityAt, addedAt),
                    addedAt = maxOf(existing.addedAt, addedAt),
                    isOffline = existing.isOffline || siteId.isLocal,
                )
            }
            entries[key] = merged
            return merged
        }

        for (item in shelfItems) {
            upsertSeed(
                siteId = item.siteId,
                mediaId = item.mediaId,
                url = item.url,
                title = item.title,
                coverUrl = item.coverUrl,
                kind = item.kind,
                addedAt = item.addedAt,
            )
        }

        for (fav in favorites) {
            val mediaKind = fav.kind.toMediaKindOrNull() ?: continue
            upsertSeed(
                siteId = fav.siteId,
                mediaId = fav.targetId,
                url = fav.url,
                title = fav.title,
                coverUrl = fav.coverUrl,
                kind = mediaKind,
                addedAt = fav.addedAt,
            )
        }

        for (watch in watchProgress) {
            val seed = upsertSeed(
                siteId = watch.siteId,
                mediaId = watch.mediaId,
                url = watch.url,
                title = watch.title,
                coverUrl = watch.coverUrl,
                kind = CompletionPolicy.watchKind(watch),
                addedAt = 0L,
            )
            val started = CompletionPolicy.isWatchStarted(watch)
            val completed = CompletionPolicy.isWatchCompleted(watch)
            val fraction = when {
                completed -> 1f
                watch.durationMs > 0L -> watch.progressFraction
                else -> seed.progressFraction
            }
            entries[seed.compositeKey] = seed.copy(
                url = watch.url.ifBlank { seed.url },
                title = watch.title.ifBlank { seed.title },
                coverUrl = watch.coverUrl.ifBlank { seed.coverUrl },
                lastActivityAt = maxOf(seed.lastActivityAt, watch.updatedAt),
                progressFraction = fraction,
                started = seed.started || started,
                completed = completed,
            )
        }

        for (reading in works) {
            val workUrl = reading.seriesUrl ?: reading.url
            val seed = upsertSeed(
                siteId = reading.siteId,
                mediaId = reading.workId,
                url = workUrl,
                title = reading.workTitle,
                coverUrl = reading.coverUrl,
                kind = reading.kind,
                addedAt = 0L,
            )
            val started = CompletionPolicy.isReadingStarted(reading)
            val completed = reading.seriesId == null && CompletionPolicy.isReadingCompleted(reading)
            val fraction = when {
                completed -> 1f
                reading.totalPages > 0 -> reading.progressFraction
                else -> seed.progressFraction
            }
            entries[seed.compositeKey] = seed.copy(
                url = workUrl.ifBlank { seed.url },
                title = reading.workTitle.ifBlank { seed.title },
                coverUrl = reading.coverUrl.ifBlank { seed.coverUrl },
                kind = reading.kind,
                lastActivityAt = maxOf(seed.lastActivityAt, reading.updatedAt),
                progressFraction = fraction,
                started = seed.started || started,
                completed = completed,
            )
        }

        for (download in downloads) {
            val seed = upsertSeed(
                siteId = download.siteId,
                mediaId = download.mediaId,
                url = download.url,
                title = download.title,
                coverUrl = download.coverUrl,
                kind = download.kind.toMediaKind(),
                addedAt = download.createdAt.takeIf { it > 0L } ?: download.updatedAt,
            )
            val offlineReady = download.status == DownloadStatus.COMPLETED
            entries[seed.compositeKey] = seed.copy(
                url = download.url.ifBlank { seed.url },
                title = download.title.ifBlank { seed.title },
                coverUrl = download.coverUrl.ifBlank { seed.coverUrl },
                lastActivityAt = maxOf(seed.lastActivityAt, download.updatedAt),
                isOffline = seed.isOffline || offlineReady,
                downloadStatus = if (seed.downloadStatus == DownloadStatus.COMPLETED) {
                    DownloadStatus.COMPLETED
                } else {
                    download.status
                },
            )
        }

        return entries.values.sortedByDescending { it.lastActivityAt }
    }

    fun evaluate(
        smartShelf: SmartShelf,
        catalog: List<SmartShelfEntry>,
        now: Long = System.currentTimeMillis(),
    ): List<SmartShelfEntry> = select(smartShelf, catalog, now).second

    private fun select(
        smartShelf: SmartShelf,
        catalog: List<SmartShelfEntry>,
        now: Long,
    ): Pair<Int, List<SmartShelfEntry>> {
        val spec = smartShelf.filterSpec.sanitized()
        rustShelf(smartShelf, spec, catalog, now, MAX_RESULTS)?.let { return it }
        val sortByAddedAt = spec.isEmpty && smartShelf.rule == SmartShelfRule.RECENT
        val sorted = matchingEntries(smartShelf, spec, catalog, now)
            .sortedByDescending { if (sortByAddedAt) it.addedAt else it.lastActivityAt }
            .toList()
        return sorted.size to sorted.take(MAX_RESULTS)
    }

    internal fun overview(shelf: SmartShelf, catalog: List<SmartShelfEntry>, now: Long): SmartShelfOverview {
        val (total, entries) = select(shelf, catalog, now)
        val covers = entries.asSequence().map { it.coverUrl }.filter(String::isNotBlank).take(3).toList()
        return SmartShelfOverview(shelf, total, covers)
    }

    fun countMatches(smartShelf: SmartShelf, catalog: List<SmartShelfEntry>, now: Long): Int {
        val spec = smartShelf.filterSpec.sanitized()
        return rustShelf(smartShelf, spec, catalog, now, 0)?.first
            ?: matchingEntries(smartShelf, spec, catalog, now).count()
    }
}
