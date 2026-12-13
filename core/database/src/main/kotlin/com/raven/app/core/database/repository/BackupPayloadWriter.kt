package com.raven.app.core.database.repository

import com.raven.app.core.database.dao.FavoriteDao
import com.raven.app.core.database.mapper.toDomain
import com.raven.app.core.database.mapper.toEntity
import com.raven.app.core.model.FavoriteItem
import com.raven.app.core.model.NovelAnnotation
import com.raven.app.core.model.RavenBackupPayload
import com.raven.app.core.model.ReadingSession
import com.raven.app.core.model.TagTranslationSource

/** Replaces the local Room library with the merged payload inside one transaction. */
internal class BackupPayloadWriter(private val daos: BackupDaos) {
    suspend fun writePayloadToDatabase(payload: RavenBackupPayload) {
        daos.watchProgressDao.deleteAll()
        if (payload.watchProgress.isNotEmpty()) {
            daos.watchProgressDao.upsertAll(payload.watchProgress.map { it.toEntity() })
        }

        daos.readingProgressDao.deleteAll()
        if (payload.readingProgress.isNotEmpty()) {
            daos.readingProgressDao.upsertAll(payload.readingProgress.map { it.toEntity() })
        }

        daos.favoriteDao.restoreFavorites(payload.favorites)

        // Delete children before parents and insert parents before children to satisfy FK constraints.
        daos.shelfItemDao.deleteAll()
        daos.shelfDao.deleteAll()
        if (payload.shelves.isNotEmpty()) {
            daos.shelfDao.upsertAll(payload.shelves.map { it.toEntity() })
        }
        if (payload.shelfItems.isNotEmpty()) {
            daos.shelfItemDao.upsertAll(payload.shelfItems.map { it.toEntity() })
        }

        daos.smartShelfDao.deleteAll()
        if (payload.smartShelves.isNotEmpty()) {
            daos.smartShelfDao.upsertAll(payload.smartShelves.map { it.toEntity() })
        }

        daos.pageBookmarkDao.deleteAll()
        if (payload.pageBookmarks.isNotEmpty()) {
            daos.pageBookmarkDao.upsertAll(payload.pageBookmarks.map { it.toEntity() })
        }

        daos.timeBookmarkDao.deleteAll()
        if (payload.timeBookmarks.isNotEmpty()) {
            daos.timeBookmarkDao.upsertAll(payload.timeBookmarks.map { it.toEntity() })
        }

        daos.imageFavoriteDao.deleteAll()
        if (payload.imageFavorites.isNotEmpty()) {
            daos.imageFavoriteDao.upsertAll(payload.imageFavorites.map { it.toEntity() })
        }

        daos.tagSubscriptionDao.deleteAll()
        if (payload.tagSubscriptions.isNotEmpty()) {
            daos.tagSubscriptionDao.upsertAll(payload.tagSubscriptions.map { it.toEntity() })
        }

        val seriesFollowDao = daos.seriesFollowDao
        seriesFollowDao?.deleteAll()
        if (seriesFollowDao != null && payload.seriesFollows.isNotEmpty()) {
            seriesFollowDao.upsertAll(payload.seriesFollows.map { it.toEntity() })
        }

        daos.savedSearchDao.deleteAll()
        if (payload.savedSearches.isNotEmpty()) {
            daos.savedSearchDao.upsertAll(payload.savedSearches.map { it.toEntity() })
        }

        daos.updateInboxDao.deleteAll()
        if (payload.updateInbox.isNotEmpty()) {
            daos.updateInboxDao.upsertAll(payload.updateInbox.map { it.toEntity() })
        }

        daos.blockedTermDao.deleteAll()
        if (payload.blockedTerms.isNotEmpty()) {
            daos.blockedTermDao.upsertAll(payload.blockedTerms.map { it.toEntity() })
        }

        daos.searchHistoryDao.deleteAll()
        if (payload.searchHistory.isNotEmpty()) {
            daos.searchHistoryDao.upsertAll(payload.searchHistory.map { it.toEntity() })
        }

        daos.playbackPreferencesDao.deleteAll()
        if (payload.playbackPreferences.isNotEmpty()) {
            daos.playbackPreferencesDao.upsertAll(payload.playbackPreferences.map { it.toEntity() })
        }

        daos.readerPreferencesDao.deleteAll()
        if (payload.readerPreferences.isNotEmpty()) {
            daos.readerPreferencesDao.upsertAll(payload.readerPreferences.map { it.toEntity() })
        }

        daos.tagTranslationDao?.let { dao ->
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

    private suspend fun replaceNovelAnnotations(rows: List<NovelAnnotation>) {
        val dao = daos.novelAnnotationDao ?: return
        dao.deleteAll()
        if (rows.isNotEmpty()) dao.upsertAll(rows.map { it.toEntity() })
    }

    private suspend fun replaceReadingSessions(rows: List<ReadingSession>) {
        val dao = daos.readingSessionDao ?: return
        dao.deleteAll()
        if (rows.isNotEmpty()) dao.upsertAll(rows.map { it.toEntity() })
    }
}

// Removing a favorite cascades to its device-local folder memberships, even inside a transaction.
internal suspend fun FavoriteDao.restoreFavorites(merged: List<FavoriteItem>) {
    val retained = merged.mapTo(hashSetOf()) { it.compositeKey }
    getAll().filterNot { it.toDomain().compositeKey in retained }.forEach { row ->
        delete(row.siteId, row.kind, row.targetId)
    }
    if (merged.isNotEmpty()) upsertAll(merged.map { it.toEntity() })
}
