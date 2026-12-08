package com.raven.app.core.database

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * v17 → v18: novel annotations, reading-time sessions, and comic reader palette/animation/tap zones.
 *
 * New `reader_preferences` columns carry NOT NULL defaults so existing global/site/book rows keep
 * their behavior. Defaults match the entity `@ColumnInfo(defaultValue = ...)` declarations so the
 * exported `18.json` matches the migrated schema.
 */
internal val MIGRATION_17_18: Migration = object : Migration(17, 18) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `novel_annotations` (" +
                "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`site_id` TEXT NOT NULL, " +
                "`media_id` TEXT NOT NULL, " +
                "`chapter_id` TEXT NOT NULL, " +
                "`chapter_title` TEXT NOT NULL DEFAULT '', " +
                "`chapter_index` INTEGER NOT NULL DEFAULT 0, " +
                "`block_index` INTEGER NOT NULL DEFAULT 0, " +
                "`start_offset` INTEGER NOT NULL DEFAULT -1, " +
                "`end_offset` INTEGER NOT NULL DEFAULT -1, " +
                "`text_excerpt` TEXT, " +
                "`note` TEXT, " +
                "`color` TEXT, " +
                "`created_at` INTEGER NOT NULL DEFAULT 0, " +
                "`updated_at` INTEGER NOT NULL DEFAULT 0)",
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_novel_annotations_site_id_media_id_chapter_id` " +
                "ON `novel_annotations` (`site_id`, `media_id`, `chapter_id`)",
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_novel_annotations_created_at` " +
                "ON `novel_annotations` (`created_at` DESC)",
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `reading_sessions` (" +
                "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`site_id` TEXT NOT NULL, " +
                "`media_id` TEXT NOT NULL, " +
                "`media_title` TEXT NOT NULL DEFAULT '', " +
                "`media_kind` TEXT NOT NULL, " +
                "`started_at` INTEGER NOT NULL, " +
                "`duration_ms` INTEGER NOT NULL, " +
                "`pages_read` INTEGER NOT NULL DEFAULT 0)",
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_reading_sessions_media_kind_started_at` " +
                "ON `reading_sessions` (`media_kind` ASC, `started_at` DESC)",
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_reading_sessions_site_id_media_id_started_at` " +
                "ON `reading_sessions` (`site_id` ASC, `media_id` ASC, `started_at` DESC)",
        )
        db.execSQL(
            "ALTER TABLE `reader_preferences` ADD COLUMN `background_palette` TEXT NOT NULL DEFAULT 'OBSIDIAN'",
        )
        db.execSQL(
            "ALTER TABLE `reader_preferences` ADD COLUMN `page_animation` TEXT NOT NULL DEFAULT 'SLIDE'",
        )
        db.execSQL("ALTER TABLE `reader_preferences` ADD COLUMN `tap_zone_actions` TEXT")
    }
}