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

/**
 * DAO bundle shared by [BackupDataRepository], [BackupSnapshotReader] and [BackupPayloadWriter] so
 * the backup DAO list is declared once instead of three times.
 *
 * Optional DAOs default to `null`, which keeps the previous "feature not wired yet" behaviour.
 */
data class BackupDaos(
    val watchProgressDao: WatchProgressDao? = null,
    val readingProgressDao: ReadingProgressDao? = null,
    val favoriteDao: FavoriteDao? = null,
    val shelfDao: ShelfDao? = null,
    val shelfItemDao: ShelfItemDao? = null,
    val smartShelfDao: SmartShelfDao? = null,
    val pageBookmarkDao: PageBookmarkDao? = null,
    val timeBookmarkDao: TimeBookmarkDao? = null,
    val imageFavoriteDao: ImageFavoriteDao? = null,
    val tagSubscriptionDao: TagSubscriptionDao? = null,
    val savedSearchDao: SavedSearchDao? = null,
    val updateInboxDao: UpdateInboxDao? = null,
    val blockedTermDao: BlockedTermDao? = null,
    val searchHistoryDao: SearchHistoryDao? = null,
    val playbackPreferencesDao: PlaybackPreferencesDao? = null,
    val readerPreferencesDao: ReaderPreferencesDao? = null,
    val seriesFollowDao: SeriesFollowDao? = null,
    val tagTranslationDao: TagTranslationDao? = null,
    val novelAnnotationDao: NovelAnnotationDao? = null,
    val readingSessionDao: ReadingSessionDao? = null,
)
