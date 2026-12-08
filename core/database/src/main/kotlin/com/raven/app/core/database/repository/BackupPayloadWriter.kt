package com.raven.app.core.database.repository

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
import com.raven.app.core.database.dao.SeriesFollowDao
import com.raven.app.core.database.dao.ShelfDao
import com.raven.app.core.database.dao.ShelfItemDao
import com.raven.app.core.database.dao.SmartShelfDao
import com.raven.app.core.database.dao.TagSubscriptionDao
import com.raven.app.core.database.dao.TagTranslationDao
import com.raven.app.core.database.dao.TimeBookmarkDao
import com.raven.app.core.database.dao.UpdateInboxDao
import com.raven.app.core.database.dao.WatchProgressDao
import com.raven.app.core.database.mapper.toEntity
import com.raven.app.core.model.NovelAnnotation
import com.raven.app.core.model.RavenBackupPayload
import com.raven.app.core.model.ReadingSession
import com.raven.app.core.model.TagTranslationSource

/** Replaces the local Room library with the merged payload inside one transaction. */
internal class BackupPayloadWriter(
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
    suspend fun writePayloadToDatabase(payload: RavenBackupPayload) {
        watchProgressDao.deleteAll()
        if (payload.watchProgress.isNotEmpty()) {
            watchProgressDao.upsertAll(payload.watchProgress.map { it.toEntity() })
        }

        readingProgressDao.deleteAll()
        if (payload.readingProgress.isNotEmpty()) {
            readingProgressDao.upsertAll(payload.readingProgress.map { it.toEntity() })
        }

        favoriteDao.deleteAll()
        if (payload.favorites.isNotEmpty()) {
            favoriteDao.upsertAll(payload.favorites.map { it.toEntity() })
        }

        // Delete children before parents and insert parents before children to satisfy FK constraints.
        shelfItemDao.deleteAll()
        shelfDao.deleteAll()
        if (payload.shelves.isNotEmpty()) {
            shelfDao.upsertAll(payload.shelves.map { it.toEntity() })
        }
        if (payload.shelfItems.isNotEmpty()) {
            shelfItemDao.upsertAll(payload.shelfItems.map { it.toEntity() })
        }

        smartShelfDao.deleteAll()
        if (payload.smartShelves.isNotEmpty()) {
            smartShelfDao.upsertAll(payload.smartShelves.map { it.toEntity() })
        }

        pageBookmarkDao.deleteAll()
        if (payload.pageBookmarks.isNotEmpty()) {
            pageBookmarkDao.upsertAll(payload.pageBookmarks.map { it.toEntity() })
        }

        timeBookmarkDao.deleteAll()
        if (payload.timeBookmarks.isNotEmpty()) {
            timeBookmarkDao.upsertAll(payload.timeBookmarks.map { it.toEntity() })
        }

        imageFavoriteDao.deleteAll()
        if (payload.imageFavorites.isNotEmpty()) {
            imageFavoriteDao.upsertAll(payload.imageFavorites.map { it.toEntity() })
        }

        tagSubscriptionDao.deleteAll()
        if (payload.tagSubscriptions.isNotEmpty()) {
            tagSubscriptionDao.upsertAll(payload.tagSubscriptions.map { it.toEntity() })
        }

        seriesFollowDao?.deleteAll()
        if (seriesFollowDao != null && payload.seriesFollows.isNotEmpty()) {
            seriesFollowDao.upsertAll(payload.seriesFollows.map { it.toEntity() })
        }

        savedSearchDao.deleteAll()
        if (payload.savedSearches.isNotEmpty()) {
            savedSearchDao.upsertAll(payload.savedSearches.map { it.toEntity() })
        }

        updateInboxDao.deleteAll()
        if (payload.updateInbox.isNotEmpty()) {
            updateInboxDao.upsertAll(payload.updateInbox.map { it.toEntity() })
        }

        blockedTermDao.deleteAll()
        if (payload.blockedTerms.isNotEmpty()) {
            blockedTermDao.upsertAll(payload.blockedTerms.map { it.toEntity() })
        }

        searchHistoryDao.deleteAll()
        if (payload.searchHistory.isNotEmpty()) {
            searchHistoryDao.upsertAll(payload.searchHistory.map { it.toEntity() })
        }

        playbackPreferencesDao.deleteAll()
        if (payload.playbackPreferences.isNotEmpty()) {
            playbackPreferencesDao.upsertAll(payload.playbackPreferences.map { it.toEntity() })
        }

        readerPreferencesDao.deleteAll()
        if (payload.readerPreferences.isNotEmpty()) {
            readerPreferencesDao.upsertAll(payload.readerPreferences.map { it.toEntity() })
        }

        tagTranslationDao?.let { dao ->
            dao.deleteBySource(TagTranslationSource.USER_CUSTOM)
            if (payload.customTagTranslations.isNotEmpty()) {
                payload.customTagTranslations
                    .map { it.copy(source = TagTranslationSource.USER_CUSTOM).toEntity() }
                    .chunked(150)
                    .forEach { chunk -> dao.upsertAll(chunk) }
            }
        }
        replaceNovelAnnotations(payload.novelAnnotations)
        replaceReadingSessions(payload.readingSessions)
    }

    // Annotations keep their ids across devices so the merge key (id) stays stable; payloads are
    // capped at RavenBackupPayload.MAX_NOVEL_ANNOTATIONS / MAX_READING_SESSIONS, so insert whole.
    private suspend fun replaceNovelAnnotations(rows: List<NovelAnnotation>) {
        val dao = novelAnnotationDao ?: return
        dao.deleteAll()
        if (rows.isNotEmpty()) dao.upsertAll(rows.map { it.toEntity() })
    }

    private suspend fun replaceReadingSessions(rows: List<ReadingSession>) {
        val dao = readingSessionDao ?: return
        dao.deleteAll()
        if (rows.isNotEmpty()) dao.upsertAll(rows.map { it.toEntity() })
    }
}
