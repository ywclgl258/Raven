package com.raven.app.core.database

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/** v14 → v15: per-work custom tag overrides (local, replaces the site tag cache for that work). */
internal val MIGRATION_14_15: Migration = object : Migration(14, 15) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `media_tag_overrides` (" +
                "`site_id` TEXT NOT NULL, `media_id` TEXT NOT NULL, " +
                "`tags_json` TEXT NOT NULL DEFAULT '[]', `updated_at` INTEGER NOT NULL, " +
                "PRIMARY KEY(`site_id`, `media_id`))",
        )
    }
}
