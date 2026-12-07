package com.raven.app.core.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.raven.app.core.database.converter.RavenTypeConverters
import com.raven.app.core.database.dao.BlockedTermDao
import com.raven.app.core.database.dao.BrowsePositionDao
import com.raven.app.core.database.dao.DownloadItemDao
import com.raven.app.core.database.dao.FavoriteDao
import com.raven.app.core.database.dao.FavoriteFolderDao
import com.raven.app.core.database.dao.ImageFavoriteDao
import com.raven.app.core.database.dao.InboxDismissedDao
import com.raven.app.core.database.dao.LibraryFtsDao
import com.raven.app.core.database.dao.LibraryQueryDao
import com.raven.app.core.database.dao.LocalMediaMetadataDao
import com.raven.app.core.database.dao.MediaLikeDao
import com.raven.app.core.database.dao.MediaTagCacheDao
import com.raven.app.core.database.dao.MediaAuthorOverrideDao
import com.raven.app.core.database.dao.MediaTagOverrideDao
import com.raven.app.core.database.dao.NovelPreferencesDao
import com.raven.app.core.database.dao.PageBookmarkDao
import com.raven.app.core.database.dao.PlaybackPreferencesDao
import com.raven.app.core.database.dao.PrivateLibraryDao
import com.raven.app.core.database.dao.ReaderPreferencesDao
import com.raven.app.core.database.dao.ReadingProgressDao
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
import com.raven.app.core.database.dao.BackupRestoreJournalDao
import com.raven.app.core.database.entity.BackupRestoreJournalEntity
import com.raven.app.core.database.entity.BlockedTermEntity
import com.raven.app.core.database.entity.BrowsePositionEntity
import com.raven.app.core.database.entity.DownloadItemEntity
import com.raven.app.core.database.entity.FavoriteEntity
import com.raven.app.core.database.entity.FavoriteFolderEntity
import com.raven.app.core.database.entity.FavoriteFolderItemEntity
import com.raven.app.core.database.entity.MediaAuthorOverrideEntity
import com.raven.app.core.database.entity.MediaTagOverrideEntity
import com.raven.app.core.database.entity.NovelPreferencesEntity
import com.raven.app.core.database.entity.ImageFavoriteEntity
import com.raven.app.core.database.entity.LibrarySearchEntity
import com.raven.app.core.database.entity.LocalMediaMetadataEntity
import com.raven.app.core.database.entity.MediaLikeEntity
import com.raven.app.core.database.entity.MediaTagCacheEntity
import com.raven.app.core.database.entity.PageBookmarkEntity
import com.raven.app.core.database.entity.PlaybackPreferencesEntity
import com.raven.app.core.database.entity.ReaderPreferencesEntity
import com.raven.app.core.database.entity.ReadingProgressEntity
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
import com.raven.app.core.database.entity.InboxDismissedEntity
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
    ],
    version = RavenDatabase.SCHEMA_VERSION,
    exportSchema = true,
)
@TypeConverters(RavenTypeConverters::class)
@Suppress("TooManyFunctions")
abstract class RavenDatabase : RoomDatabase() {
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
    abstract fun browsePositionDao(): BrowsePositionDao
    abstract fun tagTranslationDao(): TagTranslationDao
    abstract fun mediaTagCacheDao(): MediaTagCacheDao
    abstract fun mediaLikeDao(): MediaLikeDao
    abstract fun backupRestoreJournalDao(): BackupRestoreJournalDao
    abstract fun seriesFollowDao(): SeriesFollowDao
    abstract fun libraryFtsDao(): LibraryFtsDao
    abstract fun libraryQueryDao(): LibraryQueryDao
    abstract fun privateLibraryDao(): PrivateLibraryDao
    abstract fun localMediaMetadataDao(): LocalMediaMetadataDao
    abstract fun seriesSkipRuleDao(): SeriesSkipRuleDao
    abstract fun favoriteFolderDao(): FavoriteFolderDao
    abstract fun mediaAuthorOverrideDao(): MediaAuthorOverrideDao
    abstract fun mediaTagOverrideDao(): MediaTagOverrideDao
    companion object {
        const val DATABASE_NAME: String = "raven.db"
        const val SCHEMA_VERSION: Int = 16
        const val DEFAULT_WATCH_LATER_NAME: String = "稍后看"
        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `tag_translations` (
                        `namespace` TEXT NOT NULL,
                        `raw_slug` TEXT NOT NULL,
                        `source` TEXT NOT NULL,
                        `chinese_name` TEXT NOT NULL,
                        `intro` TEXT NOT NULL,
                        `updated_at` INTEGER NOT NULL,
                        PRIMARY KEY(`source`, `namespace`, `raw_slug`)
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_tag_translations_raw_slug` ON `tag_translations` (`raw_slug`)",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_tag_translations_chinese_name` ON `tag_translations` (`chinese_name`)",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_tag_translations_source` ON `tag_translations` (`source`)",
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `media_tag_cache` (
                        `site_id` TEXT NOT NULL,
                        `media_id` TEXT NOT NULL,
                        `tags_json` TEXT NOT NULL,
                        `updated_at` INTEGER NOT NULL,
                        PRIMARY KEY(`site_id`, `media_id`)
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_media_tag_cache_updated_at` ON `media_tag_cache` (`updated_at` DESC)",
                )
            }
        }
        val MIGRATION_2_3: Migration = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_shelf_items_site_id_media_id` ON `shelf_items` (`site_id`, `media_id`)",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_update_inbox_site_id_discovered_at` ON `update_inbox` (`site_id` ASC, `discovered_at` DESC)",
                )
            }
        }
        val MIGRATION_3_4: Migration = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `media_likes` (
                        `site_id` TEXT NOT NULL,
                        `media_id` TEXT NOT NULL,
                        `kind` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `url` TEXT NOT NULL,
                        `cover_url` TEXT NOT NULL,
                        `author_name` TEXT NOT NULL,
                        `tags_json` TEXT NOT NULL,
                        `liked_at` INTEGER NOT NULL,
                        PRIMARY KEY(`site_id`, `media_id`)
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_media_likes_liked_at` ON `media_likes` (`liked_at` DESC)",
                )
            }
        }
        val MIGRATION_4_5: Migration = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Shelf manual-completion override timestamp; null means "never toggled", which
                // keeps legacy rows losing to any explicit choice during backup merge.
                db.execSQL("ALTER TABLE `shelf_items` ADD COLUMN `completion_changed_at` INTEGER")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `backup_restore_journal` (
                        `id` INTEGER NOT NULL,
                        `restore_id` TEXT NOT NULL,
                        `created_at` INTEGER NOT NULL,
                        `settings_json` TEXT NOT NULL,
                        `site_languages_json` TEXT NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent(),
                )
            }
        }
        val MIGRATION_5_6: Migration = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `series_follows` (
                        `site_id` TEXT NOT NULL,
                        `series_id` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `url` TEXT NOT NULL,
                        `cover_url` TEXT NOT NULL,
                        `created_at` INTEGER NOT NULL,
                        `last_checked_at` INTEGER,
                        `seen_chapter_ids` TEXT NOT NULL,
                        PRIMARY KEY(`site_id`, `series_id`)
                    )
                    """.trimIndent(),
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_series_follows_site_id` ON `series_follows` (`site_id`)")
            }
        }

        val MIGRATION_6_7: Migration = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `reading_progress` ADD COLUMN `series_id` TEXT")
                db.execSQL("ALTER TABLE `reading_progress` ADD COLUMN `series_title` TEXT")
                db.execSQL("ALTER TABLE `reading_progress` ADD COLUMN `series_url` TEXT")
                // Legacy serial chapters encode the work as `seriesId:chapterId`; keep upgrades
                // consistent with `ReadingProgress.workId`/`toEntity()` without guessing URLs.
                db.execSQL(
                    """
                    UPDATE `reading_progress`
                    SET `series_id` = substr(`media_id`, 1, instr(`media_id`, ':') - 1)
                    WHERE `series_id` IS NULL
                      AND `kind` = 'SERIAL_COMIC'
                      AND instr(`media_id`, ':') > 1
                    """.trimIndent(),
                )
            }
        }

        val MIGRATION_7_8: Migration = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `inbox_dismissed` (
                        `entry_key` TEXT NOT NULL,
                        `source_kind` TEXT NOT NULL,
                        `source_id` TEXT NOT NULL,
                        `item_key` TEXT NOT NULL,
                        `dismissed_at` INTEGER NOT NULL,
                        PRIMARY KEY(`entry_key`)
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_inbox_dismissed_source_kind_source_id` " +
                        "ON `inbox_dismissed` (`source_kind`, `source_id`)",
                )
            }
        }

        val MIGRATION_8_9: Migration = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `reader_preferences` ADD COLUMN `color_filter` TEXT NOT NULL DEFAULT 'NONE'")
                db.execSQL("ALTER TABLE `reader_preferences` ADD COLUMN `color_filter_intensity` INTEGER NOT NULL DEFAULT 100")
                db.execSQL("ALTER TABLE `reader_preferences` ADD COLUMN `auto_trim_margins` INTEGER NOT NULL DEFAULT 0")
                LibrarySearchIndex.migrateFrom8(db)
            }
        }

        val MIGRATION_9_10: Migration = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `smart_shelves` ADD COLUMN `filter_json` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `time_bookmarks` ADD COLUMN `end_position_ms` INTEGER")
                db.execSQL("ALTER TABLE `reader_preferences` ADD COLUMN `auto_scroll_speed_dp` INTEGER NOT NULL DEFAULT 80")
                db.execSQL("ALTER TABLE `reader_preferences` ADD COLUMN `spread_page_offset` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `reader_preferences` ADD COLUMN `spread_solo_wide_pages` INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE `shelves` ADD COLUMN `is_hidden` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `series_follows` ADD COLUMN `auto_download` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `download_items` ADD COLUMN `pinned_keep` INTEGER NOT NULL DEFAULT 0")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `local_media_metadata` (
                        `local_id` TEXT NOT NULL,
                        `title` TEXT,
                        `author` TEXT,
                        `series` TEXT,
                        `language` TEXT,
                        `tags_json` TEXT,
                        `custom_cover_page` INTEGER,
                        `updated_at` INTEGER,
                        PRIMARY KEY(`local_id`)
                    )
                    """.trimIndent(),
                )
                LibrarySearchIndex.migrateFrom9(db)
            }
        }

        val MIGRATION_10_11: Migration = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `tag_subscriptions` ADD COLUMN `last_checked_at` INTEGER")
                db.execSQL("ALTER TABLE `tag_subscriptions` ADD COLUMN `avg_update_interval_ms` INTEGER")
                db.execSQL("ALTER TABLE `tag_subscriptions` ADD COLUMN `next_check_after_ms` INTEGER")
                db.execSQL("ALTER TABLE `series_follows` ADD COLUMN `avg_update_interval_ms` INTEGER")
                db.execSQL("ALTER TABLE `series_follows` ADD COLUMN `next_check_after_ms` INTEGER")
                db.execSQL("ALTER TABLE `reader_preferences` ADD COLUMN `spread_page_shift` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `reader_preferences` ADD COLUMN `tap_zone_preset` TEXT NOT NULL DEFAULT 'CLASSIC'")
                db.execSQL("ALTER TABLE `reader_preferences` ADD COLUMN `strip_page_gap_dp` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `reader_preferences` ADD COLUMN `smart_edge_background` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `reader_preferences` ADD COLUMN `auto_webtoon_detect` INTEGER NOT NULL DEFAULT 1")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `series_skip_rules` (
                        `site_id` TEXT NOT NULL,
                        `series_key` TEXT NOT NULL,
                        `intro_start_ms` INTEGER NOT NULL DEFAULT 0,
                        `intro_end_ms` INTEGER NOT NULL DEFAULT 0,
                        `outro_start_ms` INTEGER NOT NULL DEFAULT 0,
                        `auto_skip` INTEGER NOT NULL DEFAULT 1,
                        `updated_at` INTEGER NOT NULL,
                        PRIMARY KEY(`site_id`, `series_key`)
                    )
                    """.trimIndent(),
                )
                LibrarySearchIndex.migrateFrom10(db)
            }
        }

        val MIGRATION_11_12: Migration = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE saved_searches ADD COLUMN baseline_site_ids TEXT NOT NULL DEFAULT '[]'")
                // A legacy multi-site timestamp proves only that at least one site succeeded.
                db.execSQL("UPDATE saved_searches SET baseline_site_ids = site_ids " +
                    "WHERE last_checked_at IS NOT NULL AND instr(site_ids, ',') = 0")
                LibrarySearchIndex.migrateFrom11(db)
            }
        }

        val MIGRATION_12_13: Migration = object : Migration(12, 13) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `download_items` ADD COLUMN `is_site_download` INTEGER")
            }
        }

        internal val ALL_MIGRATIONS: Array<Migration> = arrayOf(
            MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6,
            MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11,
            MIGRATION_11_12, MIGRATION_12_13, MIGRATION_13_14, MIGRATION_14_15, MIGRATION_15_16,
        )

        fun build(context: Context): RavenDatabase = build(context, DATABASE_NAME)

        internal fun build(context: Context, databaseName: String): RavenDatabase =
            Room.databaseBuilder(
                context.applicationContext,
                RavenDatabase::class.java,
                databaseName,
            )
                .addMigrations(*ALL_MIGRATIONS)
                .addCallback(watchLaterSeedCallback)
                .build()
    }
}
