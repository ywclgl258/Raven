package com.raven.app.core.database.domain

import com.raven.app.core.common.RustParsers
import com.raven.app.core.database.model.BackupSummary
import com.raven.app.core.model.NovelAnnotation
import com.raven.app.core.model.RavenBackupPayload
import com.raven.app.core.model.ReadingSession
import com.raven.app.core.model.Shelf
import com.raven.app.core.model.ShelfItem
import com.raven.app.core.model.workId
import java.nio.ByteBuffer

/** Merges portable backups using the same collection limits as restore and export. */
object BackupMerger {

    fun summarize(payload: RavenBackupPayload): BackupSummary = BackupSummary(
        schemaVersion = payload.schemaVersion,
        exportedAt = payload.exportedAt,
        appVersion = payload.appVersion,
        watchHistoryCount = payload.watchProgress.size,
        readingHistoryCount = payload.readingProgress.map { it.siteId to it.workId }.distinct().size,
        favoritesCount = payload.favorites.size,
        shelvesCount = payload.shelves.size,
        shelfItemsCount = payload.shelfItems.size,
        smartShelvesCount = payload.smartShelves.size,
        pageBookmarksCount = payload.pageBookmarks.size,
        timeBookmarksCount = payload.timeBookmarks.size,
        imageFavoritesCount = payload.imageFavorites.size,
        tagSubscriptionsCount = payload.tagSubscriptions.size,
        seriesFollowsCount = payload.seriesFollows.size,
        savedSearchesCount = payload.savedSearches.size,
        updateInboxCount = payload.updateInbox.size,
        blockedTermsCount = payload.blockedTerms.size,
        searchHistoryCount = payload.searchHistory.size,
        customTagTranslationsCount = payload.customTagTranslations.size,
    )

    fun merge(
        local: RavenBackupPayload,
        incoming: RavenBackupPayload,
        now: Long = System.currentTimeMillis(),
    ): RavenBackupPayload {
        require(incoming.schemaVersion == RavenBackupPayload.CURRENT_SCHEMA_VERSION) {
            "Unsupported backup schemaVersion: ${incoming.schemaVersion}"
        }
        val (shelves, shelfItems) = mergeShelvesAndItems(
            localShelves = local.shelves,
            localItems = local.shelfItems,
            incomingShelves = incoming.shelves,
            incomingItems = incoming.shelfItems,
            now = now,
        )
        return RavenBackupPayload(
            schemaVersion = RavenBackupPayload.CURRENT_SCHEMA_VERSION,
            exportedAt = maxOf(local.exportedAt, incoming.exportedAt, now),
            appVersion = local.appVersion.ifBlank { incoming.appVersion },
            watchProgress = mergeWatchProgress(local.watchProgress, incoming.watchProgress),
            readingProgress = mergeReadingProgress(local.readingProgress, incoming.readingProgress),
            favorites = mergeFavorites(local.favorites, incoming.favorites),
            shelves = shelves,
            shelfItems = shelfItems,
            smartShelves = mergeSmartShelves(local.smartShelves, incoming.smartShelves),
            pageBookmarks = mergePageBookmarks(local.pageBookmarks, incoming.pageBookmarks),
            timeBookmarks = mergeTimeBookmarks(local.timeBookmarks, incoming.timeBookmarks),
            imageFavorites = mergeImageFavorites(local.imageFavorites, incoming.imageFavorites),
            tagSubscriptions = mergeTagSubscriptions(local.tagSubscriptions, incoming.tagSubscriptions),
            seriesFollows = mergeSeriesFollows(local.seriesFollows, incoming.seriesFollows),
            savedSearches = mergeSavedSearches(local.savedSearches, incoming.savedSearches),
            updateInbox = mergeUpdateInbox(local.updateInbox, incoming.updateInbox),
            blockedTerms = mergeBlockedTerms(local.blockedTerms, incoming.blockedTerms),
            searchHistory = mergeSearchHistory(local.searchHistory, incoming.searchHistory),
            playbackPreferences = mergePlaybackPreferences(local.playbackPreferences, incoming.playbackPreferences),
            readerPreferences = mergeReaderPreferences(local.readerPreferences, incoming.readerPreferences),
            siteLanguages = local.siteLanguages + incoming.siteLanguages,
            settings = mergePortableSettings(local.settings, incoming.settings),
            customTagTranslations = mergeCustomTagTranslations(local.customTagTranslations, incoming.customTagTranslations),
            novelAnnotations = mergeNovelAnnotations(local.novelAnnotations, incoming.novelAnnotations),
            readingSessions = mergeReadingSessions(local.readingSessions, incoming.readingSessions),
        )
    }

    internal fun retainValidCovers(shelves: List<Shelf>, items: List<ShelfItem>): List<Shelf> =
        retainValidShelfCovers(shelves, items)

    // Caps shared with the backup validator, exposed internally for the parity test.
    internal const val MAX_FAVORITES_PER_SITE: Int = RavenBackupPayload.MAX_FAVORITES_PER_SITE
    internal const val MAX_SUBSCRIPTIONS_PER_SITE: Int = RavenBackupPayload.MAX_SUBSCRIPTIONS_PER_SITE
    internal const val MAX_BLOCKED_PER_SITE: Int = RavenBackupPayload.MAX_BLOCKED_PER_SITE
}

// An annotation keeps its creation instant and anchor when edited. Room ids only identify local rows.
private data class AnnotationKey(
    val site: String,
    val book: String,
    val chapter: String,
    val block: Int,
    val start: Int,
    val end: Int,
    val created: Long,
    val legacyId: Long?,
)

private fun NovelAnnotation.mergeKey() = AnnotationKey(
    siteId.value, mediaId, chapterId, blockIndex, startOffset, endOffset, createdAt,
    id.takeIf { createdAt == 0L },
)

internal fun mergeNovelAnnotations(
    local: List<NovelAnnotation>,
    incoming: List<NovelAnnotation>,
): List<NovelAnnotation> {
    val all = local + incoming
    if (all.isEmpty()) return emptyList()
    if (12L + 28L * all.size <= MAX_DATABASE_PACKET_BYTES) {
        return checkNotNull(RustParsers.request(64, {
            val anchors = BackupKeys<AnnotationKey>()
            val anonymous = BackupKeys<NovelAnnotation>()
            int(RavenBackupPayload.MAX_NOVEL_ANNOTATIONS)
            int(local.size)
            int(all.size)
            all.forEach { row ->
                long(row.id)
                int(anchors[row.mergeKey()])
                int(if (row.createdAt == 0L) anonymous[row.copy(id = 0L)] else -1)
                flag(row.createdAt > 0 || row.id > 0)
                long(row.updatedAt)
            }
        }) {
            buildList<NovelAnnotation> {
                while (hasRemaining()) {
                    val row = source(all)
                    val id = long()
                    add(if (id == row.id) row else row.copy(id = id))
                }
            }
        }) { "Rust annotation merge (op 64) unavailable" }
    }
    val rows = local.associateByTo(linkedMapOf()) { it.id }
    val ids = local.associateTo(mutableMapOf()) { it.mergeKey() to it.id }
    // A legacy export may lack creation times and its original id may already be occupied.
    val legacy = local.filter { it.createdAt == 0L }.mapTo(hashSetOf()) { it.copy(id = 0L) }
    var nextId = (rows.keys.maxOrNull() ?: 0L) + 1
    fun allocateId(): Long {
        if (nextId <= 0L || nextId >= Long.MAX_VALUE - RavenBackupPayload.MAX_NOVEL_ANNOTATIONS) nextId = 1L
        while (nextId in rows) nextId++
        return nextId++
    }
    for (row in incoming) {
        if (row.createdAt == 0L && !legacy.add(row.copy(id = 0L))) continue
        val key = row.mergeKey()
        val current = ids[key]?.let(rows::get)
        if (current == null) {
            val id = row.id.takeIf { it in 1 until Long.MAX_VALUE && it !in rows } ?: allocateId()
            rows[id] = row.copy(id = id)
            if (row.createdAt > 0L || row.id > 0L) ids[key] = id
        } else if (row.updatedAt > current.updatedAt) {
            rows[current.id] = row.copy(id = current.id)
        }
    }
    return rows.values.sortedByDescending { it.updatedAt }.take(RavenBackupPayload.MAX_NOVEL_ANNOTATIONS)
}

/** Sessions have no client id on the wire; identical sessions are the same interval. */
internal fun mergeReadingSessions(
    local: List<ReadingSession>,
    incoming: List<ReadingSession>,
): List<ReadingSession> {
    val rows = local + incoming
    val limit = RavenBackupPayload.MAX_READING_SESSIONS
    // A pair of valid backups can hold 400,000 sessions. A single fixed-size
    // frame avoids text encoding, growing buffers and sending private identifiers.
    if (rows.isEmpty()) return emptyList()
    if (rows.size <= 2 * limit) {
        val packet = ByteBuffer.allocate(8 + rows.size * 12).putInt(limit).putInt(rows.size)
        val keys = BackupKeys<String>()
        rows.forEach { row -> packet.putInt(keys[row.intervalKey()]).putLong(row.startedAt) }
        return checkNotNull(RustParsers.binary(63, packet.array()) { indices(rows.size).map(rows::get) }) {
            "Rust reading session merge (op 63) unavailable"
        }
    }
    return rows.distinctBy(ReadingSession::intervalKey).sortedByDescending { it.startedAt }.take(limit)
}

private fun ReadingSession.intervalKey() = "${siteId.value}|$mediaId|$mediaKind|$startedAt|$durationMs|$pagesRead"
