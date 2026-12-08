package com.raven.app.core.database

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/** Migrations v8 → v13: reader fields, smart shelves, local metadata and the FTS index. */

internal val MIGRATION_8_9: Migration = object : Migration(8, 9) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `reader_preferences` ADD COLUMN `color_filter` TEXT NOT NULL DEFAULT 'NONE'")
        db.execSQL("ALTER TABLE `reader_preferences` ADD COLUMN `color_filter_intensity` INTEGER NOT NULL DEFAULT 100")
        db.execSQL("ALTER TABLE `reader_preferences` ADD COLUMN `auto_trim_margins` INTEGER NOT NULL DEFAULT 0")
        LibrarySearchIndex.migrateFrom8(db)
    }
}

internal val MIGRATION_9_10: Migration = object : Migration(9, 10) {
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

internal val MIGRATION_10_11: Migration = object : Migration(10, 11) {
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

internal val MIGRATION_11_12: Migration = object : Migration(11, 12) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE saved_searches ADD COLUMN baseline_site_ids TEXT NOT NULL DEFAULT '[]'")
        // A legacy multi-site timestamp proves only that at least one site succeeded.
        db.execSQL(
            "UPDATE saved_searches SET baseline_site_ids = site_ids " +
                "WHERE last_checked_at IS NOT NULL AND instr(site_ids, ',') = 0",
        )
        LibrarySearchIndex.migrateFrom11(db)
    }
}

internal val MIGRATION_12_13: Migration = object : Migration(12, 13) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `download_items` ADD COLUMN `is_site_download` INTEGER")
    }
}
