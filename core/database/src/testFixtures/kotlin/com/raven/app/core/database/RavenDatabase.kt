package com.raven.app.core.database

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import com.raven.app.core.database.converter.RoomRavenMediaTypeConverters
import com.raven.app.core.database.converter.RoomRavenReadingTypeConverters
import com.raven.app.core.database.converter.RoomRavenTypeConverters
import com.raven.app.core.database.dao.LibraryFtsDao
import com.raven.app.core.database.dao.ReadingSessionDao
import com.raven.app.core.database.dao.RoomBackupRestoreJournalDao
import com.raven.app.core.database.dao.RoomBlockedTermDao
import com.raven.app.core.database.dao.RoomBrowsePositionDao
import com.raven.app.core.database.dao.RoomDownloadItemDao
import com.raven.app.core.database.dao.RoomFavoriteDao
import com.raven.app.core.database.dao.RoomFavoriteFolderDao
import com.raven.app.core.database.dao.RoomFeedEventDao
import com.raven.app.core.database.dao.RoomImageFavoriteDao
import com.raven.app.core.database.dao.RoomInboxDismissedDao
import com.raven.app.core.database.dao.RoomLibraryFtsDao
import com.raven.app.core.database.dao.RoomLibraryQueryDao
import com.raven.app.core.database.dao.RoomLocalLibraryCleanupDao
import com.raven.app.core.database.dao.RoomLocalMediaMetadataDao
import com.raven.app.core.database.dao.RoomMediaAuthorOverrideDao
import com.raven.app.core.database.dao.RoomMediaLikeDao
import com.raven.app.core.database.dao.RoomMediaTagCacheDao
import com.raven.app.core.database.dao.RoomMediaTagOverrideDao
import com.raven.app.core.database.dao.RoomNovelAnnotationDao
import com.raven.app.core.database.dao.RoomNovelPreferencesDao
import com.raven.app.core.database.dao.RoomPageBookmarkDao
import com.raven.app.core.database.dao.RoomPlaybackPreferencesDao
import com.raven.app.core.database.dao.RoomPrivateLibraryDao
import com.raven.app.core.database.dao.RoomReaderPreferencesDao
import com.raven.app.core.database.dao.RoomReadingProgressDao
import com.raven.app.core.database.dao.RoomReadingSessionDao
import com.raven.app.core.database.dao.RoomSavedSearchDao
import com.raven.app.core.database.dao.RoomSearchHistoryDao
import com.raven.app.core.database.dao.RoomSeriesFollowDao
import com.raven.app.core.database.dao.RoomSeriesSkipRuleDao
import com.raven.app.core.database.dao.RoomShelfDao
import com.raven.app.core.database.dao.RoomShelfItemDao
import com.raven.app.core.database.dao.RoomSmartShelfDao
import com.raven.app.core.database.dao.RoomTagSubscriptionDao
import com.raven.app.core.database.dao.RoomTagTranslationDao
import com.raven.app.core.database.dao.RoomTimeBookmarkDao
import com.raven.app.core.database.dao.RoomUpdateInboxDao
import com.raven.app.core.database.dao.RoomWatchProgressDao
import com.raven.app.core.database.entity.RoomBackupRestoreJournalEntity
import com.raven.app.core.database.entity.RoomBlockedTermEntity
import com.raven.app.core.database.entity.RoomBrowsePositionEntity
import com.raven.app.core.database.entity.RoomDownloadItemEntity
import com.raven.app.core.database.entity.RoomFavoriteEntity
import com.raven.app.core.database.entity.RoomFavoriteFolderEntity
import com.raven.app.core.database.entity.RoomFavoriteFolderItemEntity
import com.raven.app.core.database.entity.RoomFeedEventEntity
import com.raven.app.core.database.entity.RoomImageFavoriteEntity
import com.raven.app.core.database.entity.RoomInboxDismissedEntity
import com.raven.app.core.database.entity.RoomLibrarySearchEntity
import com.raven.app.core.database.entity.RoomLocalMediaMetadataEntity
import com.raven.app.core.database.entity.RoomMediaAuthorOverrideEntity
import com.raven.app.core.database.entity.RoomMediaLikeEntity
import com.raven.app.core.database.entity.RoomMediaTagCacheEntity
import com.raven.app.core.database.entity.RoomMediaTagOverrideEntity
import com.raven.app.core.database.entity.RoomNovelAnnotationEntity
import com.raven.app.core.database.entity.RoomNovelPreferencesEntity
import com.raven.app.core.database.entity.RoomPageBookmarkEntity
import com.raven.app.core.database.entity.RoomPlaybackPreferencesEntity
import com.raven.app.core.database.entity.RoomReaderPreferencesEntity
import com.raven.app.core.database.entity.RoomReadingProgressEntity
import com.raven.app.core.database.entity.RoomReadingSessionEntity
import com.raven.app.core.database.entity.RoomSavedSearchEntity
import com.raven.app.core.database.entity.RoomSearchHistoryEntity
import com.raven.app.core.database.entity.RoomSeriesFollowEntity
import com.raven.app.core.database.entity.RoomSeriesSkipRuleEntity
import com.raven.app.core.database.entity.RoomShelfEntity
import com.raven.app.core.database.entity.RoomShelfItemEntity
import com.raven.app.core.database.entity.RoomSmartShelfEntity
import com.raven.app.core.database.entity.RoomTagSubscriptionEntity
import com.raven.app.core.database.entity.RoomTagTranslationEntity
import com.raven.app.core.database.entity.RoomTimeBookmarkEntity
import com.raven.app.core.database.entity.RoomUpdateInboxEntity
import com.raven.app.core.database.entity.RoomWatchProgressEntity

/** The historical Room schema is compiled only for migration and rollback tests. */
@Database(
    entities = [
        RoomWatchProgressEntity::class,
        RoomReadingProgressEntity::class,
        RoomFavoriteEntity::class,
        RoomShelfEntity::class,
        RoomShelfItemEntity::class,
        RoomSmartShelfEntity::class,
        RoomPageBookmarkEntity::class,
        RoomTimeBookmarkEntity::class,
        RoomImageFavoriteEntity::class,
        RoomTagSubscriptionEntity::class,
        RoomSavedSearchEntity::class,
        RoomUpdateInboxEntity::class,
        RoomInboxDismissedEntity::class,
        RoomBlockedTermEntity::class,
        RoomSearchHistoryEntity::class,
        RoomDownloadItemEntity::class,
        RoomPlaybackPreferencesEntity::class,
        RoomReaderPreferencesEntity::class,
        RoomBrowsePositionEntity::class,
        RoomTagTranslationEntity::class,
        RoomMediaTagCacheEntity::class,
        RoomMediaLikeEntity::class,
        RoomBackupRestoreJournalEntity::class,
        RoomSeriesFollowEntity::class,
        RoomLibrarySearchEntity::class,
        RoomLocalMediaMetadataEntity::class,
        RoomSeriesSkipRuleEntity::class,
        RoomFavoriteFolderEntity::class,
        RoomFavoriteFolderItemEntity::class,
        RoomMediaAuthorOverrideEntity::class,
        RoomMediaTagOverrideEntity::class,
        RoomNovelPreferencesEntity::class,
        RoomNovelAnnotationEntity::class,
        RoomReadingSessionEntity::class,
        RoomFeedEventEntity::class,
    ],
    version = RavenDatabase.SCHEMA_VERSION,
    exportSchema = true,
)
@TypeConverters(
    RoomRavenTypeConverters::class,
    RoomRavenMediaTypeConverters::class,
    RoomRavenReadingTypeConverters::class,
)
abstract class RavenDatabase : RoomDatabase() {
    abstract fun watchProgressDao(): RoomWatchProgressDao
    abstract fun readingProgressDao(): RoomReadingProgressDao
    abstract fun favoriteDao(): RoomFavoriteDao
    abstract fun shelfDao(): RoomShelfDao
    abstract fun shelfItemDao(): RoomShelfItemDao
    abstract fun smartShelfDao(): RoomSmartShelfDao
    abstract fun pageBookmarkDao(): RoomPageBookmarkDao
    abstract fun timeBookmarkDao(): RoomTimeBookmarkDao
    abstract fun imageFavoriteDao(): RoomImageFavoriteDao
    abstract fun tagSubscriptionDao(): RoomTagSubscriptionDao
    abstract fun savedSearchDao(): RoomSavedSearchDao
    abstract fun updateInboxDao(): RoomUpdateInboxDao
    abstract fun inboxDismissedDao(): RoomInboxDismissedDao
    abstract fun blockedTermDao(): RoomBlockedTermDao
    abstract fun searchHistoryDao(): RoomSearchHistoryDao
    abstract fun downloadItemDao(): RoomDownloadItemDao
    abstract fun playbackPreferencesDao(): RoomPlaybackPreferencesDao
    abstract fun readerPreferencesDao(): RoomReaderPreferencesDao
    abstract fun novelPreferencesDao(): RoomNovelPreferencesDao
    abstract fun novelAnnotationDao(): RoomNovelAnnotationDao
    protected abstract fun roomReadingSessionDao(): RoomReadingSessionDao
    fun readingSessionDao(): ReadingSessionDao = roomReadingSessionDao()
    abstract fun browsePositionDao(): RoomBrowsePositionDao
    abstract fun tagTranslationDao(): RoomTagTranslationDao
    abstract fun mediaTagCacheDao(): RoomMediaTagCacheDao
    abstract fun mediaLikeDao(): RoomMediaLikeDao
    abstract fun backupRestoreJournalDao(): RoomBackupRestoreJournalDao
    abstract fun seriesFollowDao(): RoomSeriesFollowDao
    protected abstract fun roomLibraryFtsDao(): RoomLibraryFtsDao
    fun libraryFtsDao(): LibraryFtsDao = roomLibraryFtsDao()
    abstract fun libraryQueryDao(): RoomLibraryQueryDao
    abstract fun privateLibraryDao(): RoomPrivateLibraryDao
    abstract fun localMediaMetadataDao(): RoomLocalMediaMetadataDao
    abstract fun seriesSkipRuleDao(): RoomSeriesSkipRuleDao
    abstract fun favoriteFolderDao(): RoomFavoriteFolderDao
    abstract fun mediaAuthorOverrideDao(): RoomMediaAuthorOverrideDao
    abstract fun mediaTagOverrideDao(): RoomMediaTagOverrideDao
    abstract fun localLibraryCleanupDao(): RoomLocalLibraryCleanupDao
    abstract fun feedEventDao(): RoomFeedEventDao

    companion object {
        const val SCHEMA_VERSION: Int = 20
        // database.identityHash in the Room schema embedded by Rust. CutoverDatabaseTest checks the pin.
        const val ROOM_IDENTITY_HASH: String = "74047ca8c105f67faf8f8bac9b4f65da"
    }
}
