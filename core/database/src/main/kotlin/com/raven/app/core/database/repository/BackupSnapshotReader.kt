package com.raven.app.core.database.repository

import com.raven.app.core.database.RavenDatabase
import com.raven.app.core.database.dao.BlockedTermDao
import com.raven.app.core.database.dao.FavoriteDao
import com.raven.app.core.database.dao.ImageFavoriteDao
import com.raven.app.core.database.dao.NovelAnnotationDao
import com.raven.app.core.database.dao.PageBookmarkDao
import com.raven.app.core.database.dao.PlaybackPreferencesDao
import com.raven.app.core.database.dao.ReaderPreferencesDao
import com.raven.app.core.database.dao.ReadingProgressDao
import com.raven.app.core.database.dao.ReadingSessionDao
import com.raven.app.core.database.dao.SavedSearchDao
import com.raven.app.core.database.dao.SearchHistoryDao
import com.raven.app.core.database.dao.ShelfDao
import com.raven.app.core.database.dao.ShelfItemDao
import com.raven.app.core.database.dao.SmartShelfDao
import com.raven.app.core.database.dao.SeriesFollowDao
import com.raven.app.core.database.dao.TagSubscriptionDao
import com.raven.app.core.database.dao.TagTranslationDao
import com.raven.app.core.database.dao.TimeBookmarkDao
import com.raven.app.core.database.dao.UpdateInboxDao
import com.raven.app.core.database.dao.WatchProgressDao
import com.raven.app.core.database.mapper.toDomain
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.RavenBackupPayload
import com.raven.app.core.model.Shelf
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagTranslationSource

/** Reads the full local Room library into a [RavenBackupPayload] snapshot. */
internal class BackupSnapshotReader(
    private val watchProgressDao: WatchProgressDao,
    private val readingProgressDao: ReadingProgressDao,
    private val favoriteDao: FavoriteDao,
    private val shelfDao: ShelfDao,
    private val shelfItemDao: ShelfItemDao,
    private val smartShelfDao: SmartShelfDao,
    private val pageBookmarkDao: PageBookmarkDao,
    private val timeBookmarkDao: TimeBookmarkDao,
    private val imageFavoriteDao: ImageFavoriteDao,
    private val tagSubscriptionDao: TagSubscriptionDao,
    private val seriesFollowDao: SeriesFollowDao?,
    private val savedSearchDao: SavedSearchDao,
    private val updateInboxDao: UpdateInboxDao,
    private val blockedTermDao: BlockedTermDao,
    private val searchHistoryDao: SearchHistoryDao,
    private val playbackPreferencesDao: PlaybackPreferencesDao,
    private val readerPreferencesDao: ReaderPreferencesDao,
    private val tagTranslationDao: TagTranslationDao?,
    private val novelAnnotationDao: NovelAnnotationDao? = null,
    private val readingSessionDao: ReadingSessionDao? = null,
) {
    suspend fun readLocalSnapshot(
        appVersion: String,
        now: Long,
        siteLanguages: Map<SiteId, ComicLanguage>,
        portableSettings: Map<String, String>,
    ): RavenBackupPayload {
        val shelves = shelfDao.getAll().map { it.toDomain() }.let { existing ->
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
        val imageFavorites = imageFavoriteDao.getAll().map { it.toDomain() }
        return RavenBackupPayload(
            schemaVersion = RavenBackupPayload.CURRENT_SCHEMA_VERSION,
            exportedAt = now,
            appVersion = appVersion,
            watchProgress = watchProgressDao.getAll().map { it.toDomain() },
            readingProgress = readingProgressDao.getAll().map { it.toDomain() },
            favorites = favoriteDao.getAll().map { it.toDomain() },
            shelves = shelves,
            shelfItems = shelfItemDao.getAll().map { it.toDomain() },
            smartShelves = smartShelfDao.getAll().map { it.toDomain() },
            pageBookmarks = pageBookmarkDao.getAll().map { it.toDomain() },
            timeBookmarks = timeBookmarkDao.getAll().map { it.toDomain() },
            imageFavorites = imageFavorites,
            tagSubscriptions = tagSubscriptionDao.getAll().map { it.toDomain() },
            seriesFollows = seriesFollowDao?.getAll()?.map { it.toDomain() }.orEmpty(),
            savedSearches = savedSearchDao.getAll().map { it.toDomain() },
            updateInbox = updateInboxDao.getAll().map { it.toDomain() },
            blockedTerms = blockedTermDao.getAll().map { it.toDomain() },
            searchHistory = searchHistoryDao.getAll().map { it.toDomain() },
            playbackPreferences = playbackPreferencesDao.getAll().map { it.toDomain() },
            readerPreferences = readerPreferencesDao.getAll().map { it.toDomain() },
            siteLanguages = siteLanguages,
            settings = portableSettings,
            customTagTranslations = tagTranslationDao
                ?.getBySource(TagTranslationSource.USER_CUSTOM)
                ?.map { it.toDomain() }
                .orEmpty(),
            novelAnnotations = novelAnnotationDao?.getAll()?.map { it.toDomain() }.orEmpty(),
            readingSessions = readingSessionDao?.getAll()?.map { it.toDomain() }.orEmpty(),
        )
    }
}
