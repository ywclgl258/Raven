package com.raven.app.core.database

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * v18 → v19: adds the device-local `feed_events` interaction log.
 *
 * The table is append-only and stores no user content beyond the site and media identifiers that
 * already exist in the library, so no existing row needs a backfill.
 */
internal val MIGRATION_18_19: Migration = object : Migration(18, 19) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `feed_events` (" +
                "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`site_id` TEXT NOT NULL, " +
                "`media_id` TEXT NOT NULL, " +
                "`event_type` TEXT NOT NULL, " +
                "`occurred_at` INTEGER NOT NULL)",
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_feed_events_site_id_media_id` " +
                "ON `feed_events` (`site_id`, `media_id`)",
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_feed_events_occurred_at` " +
                "ON `feed_events` (`occurred_at`)",
        )
    }
}
