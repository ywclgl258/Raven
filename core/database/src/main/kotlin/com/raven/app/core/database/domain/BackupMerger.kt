package com.raven.app.core.database.domain

import com.raven.app.core.database.model.BackupSummary
import com.raven.app.core.model.NovelAnnotation
import com.raven.app.core.model.RavenBackupPayload
import com.raven.app.core.model.ReadingSession
import com.raven.app.core.model.Shelf
import com.raven.app.core.model.ShelfItem
import com.raven.app.core.model.workId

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

/**
 * Annotations are keyed by their stable row id: local rows win on a tie, an incoming row with a
 * newer `updatedAt` replaces the local one, and incoming-only rows are renumbered above the local
 * max so they can never collide with local ids.
 */
internal fun mergeNovelAnnotations(
    local: List<NovelAnnotation>,
    incoming: List<NovelAnnotation>,
): List<NovelAnnotation> {
    val byId = local.filter { it.id > 0L }.associateByTo(linkedMapOf()) { it.id }
    var nextId = (byId.keys.maxOrNull() ?: 0L) + 1L
    for (row in incoming) {
        val current = byId[row.id]
        if (current != null) {
            if (row.updatedAt > current.updatedAt) byId[row.id] = row
        } else {
            byId[nextId++] = row.copy(id = nextId - 1)
        }
    }
    return byId.values.sortedByDescending { it.updatedAt }.take(RavenBackupPayload.MAX_NOVEL_ANNOTATIONS)
}

/** Sessions have no client id on the wire; identical sessions are the same interval. */
internal fun mergeReadingSessions(
    local: List<ReadingSession>,
    incoming: List<ReadingSession>,
): List<ReadingSession> = (local + incoming)
    .distinctBy { session ->
        listOf(
            session.siteId.value,
            session.mediaId,
            session.mediaKind,
            session.startedAt.toString(),
            session.durationMs.toString(),
            session.pagesRead.toString(),
        ).joinToString("|")
    }
    .sortedByDescending { it.startedAt }
    .take(RavenBackupPayload.MAX_READING_SESSIONS)
