package com.raven.app.core.database

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * v19 → v20: stores a tag snapshot on every offline download so filter/grouping metadata
 * survives media-tag cache pruning.
 */
internal val MIGRATION_19_20: Migration = object : Migration(19, 20) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "ALTER TABLE `download_items` ADD COLUMN `tags_json` TEXT NOT NULL DEFAULT '[]'",
        )
    }
}
