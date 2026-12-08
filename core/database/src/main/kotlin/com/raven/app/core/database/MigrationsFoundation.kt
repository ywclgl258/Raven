package com.raven.app.core.database

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/** Migrations v1 → v8: tag cache, subscriptions, likes, completion journal and series follows. */

internal val MIGRATION_1_2: Migration = object : Migration(1, 2) {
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
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_tag_translations_raw_slug` ON `tag_translations` (`raw_slug`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_tag_translations_chinese_name` ON `tag_translations` (`chinese_name`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_tag_translations_source` ON `tag_translations` (`source`)")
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
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_media_tag_cache_updated_at` ON `media_tag_cache` (`updated_at` DESC)")
    }
}

internal val MIGRATION_2_3: Migration = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_shelf_items_site_id_media_id` ON `shelf_items` (`site_id`, `media_id`)")
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_update_inbox_site_id_discovered_at` " +
                "ON `update_inbox` (`site_id` ASC, `discovered_at` DESC)",
        )
    }
}

internal val MIGRATION_3_4: Migration = object : Migration(3, 4) {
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
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_media_likes_liked_at` ON `media_likes` (`liked_at` DESC)")
    }
}

internal val MIGRATION_4_5: Migration = object : Migration(4, 5) {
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

internal val MIGRATION_5_6: Migration = object : Migration(5, 6) {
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

internal val MIGRATION_6_7: Migration = object : Migration(6, 7) {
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

internal val MIGRATION_7_8: Migration = object : Migration(7, 8) {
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
