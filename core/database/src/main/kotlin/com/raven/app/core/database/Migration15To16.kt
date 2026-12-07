package com.raven.app.core.database

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/** v15 → v16: persistent subtitle offset + per-book novel typography overrides. */
internal val MIGRATION_15_16: Migration = object : Migration(15, 16) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "ALTER TABLE `playback_preferences` " +
                "ADD COLUMN `subtitle_offset_ms` INTEGER NOT NULL DEFAULT 0",
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `novel_preferences` (" +
                "`site_id` TEXT NOT NULL, `media_id` TEXT NOT NULL, " +
                "`font_size_sp` INTEGER NOT NULL, `line_height` REAL NOT NULL, " +
                "`paragraph_spacing_dp` INTEGER NOT NULL, " +
                "`paragraph_indent_chars` INTEGER NOT NULL, " +
                "`horizontal_margin_dp` INTEGER NOT NULL, " +
                "`reading_direction` TEXT NOT NULL, `theme_id` TEXT NOT NULL, " +
                "`keep_screen_on` INTEGER NOT NULL, " +
                "`brightness_percent` INTEGER NOT NULL DEFAULT 100, " +
                "`auto_scroll_speed_dp` INTEGER NOT NULL DEFAULT 0, " +
                "PRIMARY KEY(`site_id`, `media_id`))",
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_novel_preferences_site_id` " +
                "ON `novel_preferences` (`site_id`)",
        )
    }
}
