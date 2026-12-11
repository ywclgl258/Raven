package com.raven.app.core.database.repository

import com.raven.app.core.database.RavenDatabase
import com.raven.app.core.database.mapper.toDomain
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.RavenBackupPayload
import com.raven.app.core.model.Shelf
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagTranslationSource

/** Reads the full local Room library into a [RavenBackupPayload] snapshot. */
internal class BackupSnapshotReader(private val daos: BackupDaos) {
    suspend fun readLocalSnapshot(
        appVersion: String,
        now: Long,
        siteLanguages: Map<SiteId, ComicLanguage>,
        portableSettings: Map<String, String>,
    ): RavenBackupPayload {
        val shelves = daos.shelfDao.getAll().map { it.toDomain() }.let { existing ->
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
        val imageFavorites = daos.imageFavoriteDao.getAll().map { it.toDomain() }
        return RavenBackupPayload(
            schemaVersion = RavenBackupPayload.CURRENT_SCHEMA_VERSION,
            exportedAt = now,
            appVersion = appVersion,
            watchProgress = daos.watchProgressDao.getAll().map { it.toDomain() },
            readingProgress = daos.readingProgressDao.getAll().map { it.toDomain() },
            favorites = daos.favoriteDao.getAll().map { it.toDomain() },
            shelves = shelves,
            shelfItems = daos.shelfItemDao.getAll().map { it.toDomain() },
            smartShelves = daos.smartShelfDao.getAll().map { it.toDomain() },
            pageBookmarks = daos.pageBookmarkDao.getAll().map { it.toDomain() },
            timeBookmarks = daos.timeBookmarkDao.getAll().map { it.toDomain() },
            imageFavorites = imageFavorites,
            tagSubscriptions = daos.tagSubscriptionDao.getAll().map { it.toDomain() },
            seriesFollows = daos.seriesFollowDao?.getAll()?.map { it.toDomain() }.orEmpty(),
            savedSearches = daos.savedSearchDao.getAll().map { it.toDomain() },
            updateInbox = daos.updateInboxDao.getAll().map { it.toDomain() },
            blockedTerms = daos.blockedTermDao.getAll().map { it.toDomain() },
            searchHistory = daos.searchHistoryDao.getAll().map { it.toDomain() },
            playbackPreferences = daos.playbackPreferencesDao.getAll().map { it.toDomain() },
            readerPreferences = daos.readerPreferencesDao.getAll().map { it.toDomain() },
            siteLanguages = siteLanguages,
            settings = portableSettings,
            customTagTranslations = daos.tagTranslationDao
                ?.getBySource(TagTranslationSource.USER_CUSTOM)
                ?.map { it.toDomain() }
                .orEmpty(),
            novelAnnotations = daos.novelAnnotationDao?.getAll()?.map { it.toDomain() }.orEmpty(),
            readingSessions = daos.readingSessionDao?.getAll()?.map { it.toDomain() }.orEmpty(),
        )
    }
}
