package com.raven.app.core.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import com.raven.app.core.database.converter.RavenMediaTypeConverters
import com.raven.app.core.database.converter.RavenReadingTypeConverters
import com.raven.app.core.database.converter.RavenTypeConverters
import com.raven.app.core.database.dao.BackupRestoreJournalDao
import com.raven.app.core.database.dao.BlockedTermDao
import com.raven.app.core.database.dao.BrowsePositionDao
import com.raven.app.core.database.dao.DownloadItemDao
import com.raven.app.core.database.dao.FavoriteDao
import com.raven.app.core.database.dao.FavoriteFolderDao
import com.raven.app.core.database.dao.FeedEventDao
import com.raven.app.core.database.dao.ImageFavoriteDao
import com.raven.app.core.database.dao.InboxDismissedDao
import com.raven.app.core.database.dao.LibraryFtsDao
import com.raven.app.core.database.dao.RoomLibraryFtsDao
import com.raven.app.core.database.dao.LibraryQueryDao
import com.raven.app.core.database.dao.LocalLibraryCleanupDao
import com.raven.app.core.database.dao.LocalMediaMetadataDao
import com.raven.app.core.database.dao.MediaAuthorOverrideDao
import com.raven.app.core.database.dao.MediaLikeDao
import com.raven.app.core.database.dao.MediaTagCacheDao
import com.raven.app.core.database.dao.MediaTagOverrideDao
import com.raven.app.core.database.dao.NovelAnnotationDao
import com.raven.app.core.database.dao.NovelPreferencesDao
import com.raven.app.core.database.dao.PageBookmarkDao
import com.raven.app.core.database.dao.PlaybackPreferencesDao
import com.raven.app.core.database.dao.PrivateLibraryDao
import com.raven.app.core.database.dao.ReaderPreferencesDao
import com.raven.app.core.database.dao.ReadingProgressDao
import com.raven.app.core.database.dao.ReadingSessionDao
import com.raven.app.core.database.dao.RoomReadingSessionDao
import com.raven.app.core.database.dao.SavedSearchDao
import com.raven.app.core.database.dao.SeriesFollowDao
import com.raven.app.core.database.dao.SeriesSkipRuleDao
import com.raven.app.core.database.dao.SearchHistoryDao
import com.raven.app.core.database.dao.ShelfDao
import com.raven.app.core.database.dao.ShelfItemDao
import com.raven.app.core.database.dao.SmartShelfDao
import com.raven.app.core.database.dao.TagSubscriptionDao
import com.raven.app.core.database.dao.TagTranslationDao
import com.raven.app.core.database.dao.TimeBookmarkDao
import com.raven.app.core.database.dao.UpdateInboxDao
import com.raven.app.core.database.dao.WatchProgressDao
import com.raven.app.core.database.entity.BackupRestoreJournalEntity
import com.raven.app.core.database.entity.BlockedTermEntity
import com.raven.app.core.database.entity.BrowsePositionEntity
import com.raven.app.core.database.entity.DownloadItemEntity
import com.raven.app.core.database.entity.FavoriteEntity
import com.raven.app.core.database.entity.FavoriteFolderEntity
import com.raven.app.core.database.entity.FavoriteFolderItemEntity
import com.raven.app.core.database.entity.FeedEventEntity
import com.raven.app.core.database.entity.ImageFavoriteEntity
import com.raven.app.core.database.entity.InboxDismissedEntity
import com.raven.app.core.database.entity.LibrarySearchEntity
import com.raven.app.core.database.entity.LocalMediaMetadataEntity
import com.raven.app.core.database.entity.MediaAuthorOverrideEntity
import com.raven.app.core.database.entity.MediaLikeEntity
import com.raven.app.core.database.entity.MediaTagCacheEntity
import com.raven.app.core.database.entity.MediaTagOverrideEntity
import com.raven.app.core.database.entity.NovelAnnotationEntity
import com.raven.app.core.database.entity.NovelPreferencesEntity
import com.raven.app.core.database.entity.PageBookmarkEntity
import com.raven.app.core.database.entity.PlaybackPreferencesEntity
import com.raven.app.core.database.entity.ReaderPreferencesEntity
import com.raven.app.core.database.entity.ReadingProgressEntity
import com.raven.app.core.database.entity.ReadingSessionEntity
import com.raven.app.core.database.entity.SavedSearchEntity
import com.raven.app.core.database.entity.SearchHistoryEntity
import com.raven.app.core.database.entity.SeriesFollowEntity
import com.raven.app.core.database.entity.SeriesSkipRuleEntity
import com.raven.app.core.database.entity.ShelfEntity
import com.raven.app.core.database.entity.ShelfItemEntity
import com.raven.app.core.database.entity.SmartShelfEntity
import com.raven.app.core.database.entity.TagSubscriptionEntity
import com.raven.app.core.database.entity.TagTranslationEntity
import com.raven.app.core.database.entity.TimeBookmarkEntity
import com.raven.app.core.database.entity.UpdateInboxEntity
import com.raven.app.core.database.entity.WatchProgressEntity

@Database(
    entities = [
        WatchProgressEntity::class,
        ReadingProgressEntity::class,
        FavoriteEntity::class,
        ShelfEntity::class,
        ShelfItemEntity::class,
        SmartShelfEntity::class,
        PageBookmarkEntity::class,
        TimeBookmarkEntity::class,
        ImageFavoriteEntity::class,
        TagSubscriptionEntity::class,
        SavedSearchEntity::class,
        UpdateInboxEntity::class,
        InboxDismissedEntity::class,
        BlockedTermEntity::class,
        SearchHistoryEntity::class,
        DownloadItemEntity::class,
        PlaybackPreferencesEntity::class,
        ReaderPreferencesEntity::class,
        BrowsePositionEntity::class,
        TagTranslationEntity::class,
        MediaTagCacheEntity::class,
        MediaLikeEntity::class,
        BackupRestoreJournalEntity::class,
        SeriesFollowEntity::class,
        LibrarySearchEntity::class,
        LocalMediaMetadataEntity::class,
        SeriesSkipRuleEntity::class,
        FavoriteFolderEntity::class,
        FavoriteFolderItemEntity::class,
        MediaAuthorOverrideEntity::class,
        MediaTagOverrideEntity::class,
        NovelPreferencesEntity::class,
        NovelAnnotationEntity::class,
        ReadingSessionEntity::class,
        FeedEventEntity::class,
    ],
    version = RavenDatabase.SCHEMA_VERSION,
    exportSchema = true,
)
@TypeConverters(
    RavenTypeConverters::class,
    RavenMediaTypeConverters::class,
    RavenReadingTypeConverters::class,
)
abstract class RavenDatabase : RoomDatabase() {
    internal abstract fun nativeQueries(): NativeQueries
    abstract fun watchProgressDao(): WatchProgressDao
    abstract fun readingProgressDao(): ReadingProgressDao
    abstract fun favoriteDao(): FavoriteDao
    abstract fun shelfDao(): ShelfDao
    abstract fun shelfItemDao(): ShelfItemDao
    abstract fun smartShelfDao(): SmartShelfDao
    abstract fun pageBookmarkDao(): PageBookmarkDao
    abstract fun timeBookmarkDao(): TimeBookmarkDao
    abstract fun imageFavoriteDao(): ImageFavoriteDao
    abstract fun tagSubscriptionDao(): TagSubscriptionDao
    abstract fun savedSearchDao(): SavedSearchDao
    abstract fun updateInboxDao(): UpdateInboxDao
    abstract fun inboxDismissedDao(): InboxDismissedDao
    abstract fun blockedTermDao(): BlockedTermDao
    abstract fun searchHistoryDao(): SearchHistoryDao
    abstract fun downloadItemDao(): DownloadItemDao
    abstract fun playbackPreferencesDao(): PlaybackPreferencesDao
    abstract fun readerPreferencesDao(): ReaderPreferencesDao
    abstract fun novelPreferencesDao(): NovelPreferencesDao
    abstract fun novelAnnotationDao(): NovelAnnotationDao
    protected abstract fun roomReadingSessionDao(): RoomReadingSessionDao
    fun readingSessionDao(): ReadingSessionDao = roomReadingSessionDao()
    abstract fun browsePositionDao(): BrowsePositionDao
    abstract fun tagTranslationDao(): TagTranslationDao
    abstract fun mediaTagCacheDao(): MediaTagCacheDao
    abstract fun mediaLikeDao(): MediaLikeDao
    abstract fun backupRestoreJournalDao(): BackupRestoreJournalDao
    abstract fun seriesFollowDao(): SeriesFollowDao
    protected abstract fun roomLibraryFtsDao(): RoomLibraryFtsDao
    fun libraryFtsDao(): LibraryFtsDao = roomLibraryFtsDao()
    abstract fun libraryQueryDao(): LibraryQueryDao
    abstract fun privateLibraryDao(): PrivateLibraryDao
    abstract fun localMediaMetadataDao(): LocalMediaMetadataDao
    abstract fun seriesSkipRuleDao(): SeriesSkipRuleDao
    abstract fun favoriteFolderDao(): FavoriteFolderDao
    abstract fun mediaAuthorOverrideDao(): MediaAuthorOverrideDao
    abstract fun mediaTagOverrideDao(): MediaTagOverrideDao
    abstract fun localLibraryCleanupDao(): LocalLibraryCleanupDao
    abstract fun feedEventDao(): FeedEventDao

    companion object {
        const val DATABASE_NAME: String = "raven.db"
        const val SCHEMA_VERSION: Int = 20
        const val DEFAULT_WATCH_LATER_NAME: String = "稍后看"

        internal val ALL_MIGRATIONS: Array<Migration> = arrayOf(
            MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6,
            MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11,
            MIGRATION_11_12, MIGRATION_12_13, MIGRATION_13_14, MIGRATION_14_15, MIGRATION_15_16,
            MIGRATION_16_17, MIGRATION_17_18, MIGRATION_18_19, MIGRATION_19_20,
        ).map(::NativeSchemaMigration).toTypedArray<Migration>()

        fun build(context: Context): RavenDatabase =
            build(context, DATABASE_NAME, seedWithRoomCallback = true)

        internal fun build(
            context: Context,
            databaseName: String,
            seedWithRoomCallback: Boolean = true,
        ): RavenDatabase =
            Room.databaseBuilder(
                context.applicationContext,
                RavenDatabase::class.java,
                databaseName,
            )
                .addMigrations(*ALL_MIGRATIONS)
                .apply { if (seedWithRoomCallback) addCallback(watchLaterSeedCallback) }
                .build()
    }
}
