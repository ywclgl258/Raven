package com.raven.app.core.database.repository

import com.raven.app.core.database.DatabaseTransactionRunner
import com.raven.app.core.database.RavenDatabase
import com.raven.app.core.database.Select
import com.raven.app.core.database.mapper.toDomain
import com.raven.app.core.database.read
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.RavenBackupPayload
import com.raven.app.core.model.Shelf
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagTranslationSource

/** Reads the full local Room library into a [RavenBackupPayload] snapshot. */
internal class BackupSnapshotReader(
    private val daos: BackupDaos,
    private val transactionRunner: DatabaseTransactionRunner,
) {
    suspend fun readLocalSnapshot(
        appVersion: String,
        now: Long,
        siteLanguages: Map<SiteId, ComicLanguage>,
        portableSettings: Map<String, String>,
    ): RavenBackupPayload {
        val shelves = transactionRunner.read(Select.Shelves, native = { loadShelf(it) }) {
            checkNotNull(daos.shelfDao).getAll()
        }.map { it.toDomain() }.let { existing ->
            if (existing.any { it.id == Shelf.WATCH_LATER_ID }) {
                existing
            } else {
                listOf(
                    Shelf(
                        id = Shelf.WATCH_LATER_ID,
                        name = RavenDatabase.DEFAULT_WATCH_LATER_NAME,
                        isSystem = true,
                        createdAt = now,
                        modifiedAt = now,
                    ),
                ) + existing
            }
        }
        // Local rows keep their on-device URI while inside the merge pipeline; only the exported
        // copy is scrubbed (see [toPortableExport]). Stripping here used to feed a scrubbed
        // snapshot back into the merge and permanently drop local preview paths.
        val imageFavorites =
            transactionRunner.read(Select.Images, native = { loadImageFavorite(it) }) {
                checkNotNull(daos.imageFavoriteDao).getAll()
            }.map { it.toDomain() }
        return RavenBackupPayload(
            schemaVersion = RavenBackupPayload.CURRENT_SCHEMA_VERSION,
            exportedAt = now,
            appVersion = appVersion,
            watchProgress =
                transactionRunner.read(Select.Watches, native = { loadWatchProgress(it) }) {
                    checkNotNull(daos.watchProgressDao).getAll()
                }.map { it.toDomain() },
            readingProgress =
                transactionRunner.read(Select.Readings, native = { loadReadingProgress(it) }) {
                    checkNotNull(daos.readingProgressDao).getAll()
                }.map { it.toDomain() },
            favorites =
                transactionRunner.read(Select.Favorites, native = { loadFavorite(it) }) {
                    checkNotNull(daos.favoriteDao).getAll()
                }.map { it.toDomain() },
            shelves = shelves,
            shelfItems =
                transactionRunner.read(Select.AllShelfItems, native = { loadShelfItem(it) }) {
                    checkNotNull(daos.shelfItemDao).getAll()
                }.map { it.toDomain() },
            smartShelves =
                transactionRunner.read(Select.SmartShelves, native = { loadSmartShelf(it) }) {
                    checkNotNull(daos.smartShelfDao).getAll()
                }.map { it.toDomain() },
            pageBookmarks =
                transactionRunner.read(Select.Pages, native = { loadPageBookmark(it) }) {
                    checkNotNull(daos.pageBookmarkDao).getAll()
                }.map { it.toDomain() },
            timeBookmarks =
                transactionRunner.read(Select.Times, native = { loadTimeBookmark(it) }) {
                    checkNotNull(daos.timeBookmarkDao).getAll()
                }.map { it.toDomain() },
            imageFavorites = imageFavorites,
            tagSubscriptions =
                transactionRunner.read(Select.Subscriptions, native = { loadTagSubscription(it) }) {
                    checkNotNull(daos.tagSubscriptionDao).getAll()
                }.map { it.toDomain() },
            seriesFollows = daos.seriesFollowDao?.let { dao ->
                transactionRunner.read(Select.Series, native = { loadSeriesFollow(it) }) {
                    dao.getAll()
                }.map { it.toDomain() }
            }.orEmpty(),
            savedSearches =
                transactionRunner.read(Select.SavedSearches, native = { loadSavedSearch(it) }) {
                    checkNotNull(daos.savedSearchDao).getAll()
                }.map { it.toDomain() },
            updateInbox =
                transactionRunner.read(Select.Inbox, native = { loadUpdateInbox(it) }) {
                    checkNotNull(daos.updateInboxDao).getAll()
                }.map { it.toDomain() },
            blockedTerms =
                transactionRunner.read(Select.BlockedTerms, native = { loadBlockedTerm(it) }) {
                    checkNotNull(daos.blockedTermDao).getAll()
                }.map { it.toDomain() },
            searchHistory =
                transactionRunner.read(Select.BackupSearchHistory, native = { loadSearchHistory(it) }) {
                    checkNotNull(daos.searchHistoryDao).getAll()
                }.map { it.toDomain() },
            playbackPreferences =
                transactionRunner.read(Select.Playbacks, native = { loadPlaybackPreferences(it) }) {
                    checkNotNull(daos.playbackPreferencesDao).getAll()
                }.map { it.toDomain() },
            readerPreferences =
                transactionRunner.read(Select.Readers, native = { loadReaderPreferences(it) }) {
                    checkNotNull(daos.readerPreferencesDao).getAll()
                }.map { it.toDomain() },
            siteLanguages = siteLanguages,
            settings = portableSettings,
            customTagTranslations = daos.tagTranslationDao?.let { dao ->
                transactionRunner.read(Select.Translations, TagTranslationSource.USER_CUSTOM.name, native = { loadTagTranslation(it) }) {
                    dao.getBySource(TagTranslationSource.USER_CUSTOM)
                }.map { it.toDomain() }
            }.orEmpty(),
            novelAnnotations = daos.novelAnnotationDao?.let { dao ->
                transactionRunner.read(Select.Annotations, native = { loadNovelAnnotation(it) }) {
                    dao.getAll()
                }.map { it.toDomain() }
            }.orEmpty(),
            readingSessions = daos.readingSessionDao?.let { dao ->
                transactionRunner.read(Select.Sessions, native = { loadReadingSession(it) }) {
                    dao.getAll()
                }.map { it.toDomain() }
            }.orEmpty(),
        )
    }
}
