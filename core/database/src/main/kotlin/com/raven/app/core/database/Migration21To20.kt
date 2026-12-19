package com.raven.app.core.database

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * v21 → v20 compatibility bridge: Rust `raven-db` only adds the standalone `app_settings` table
 * at schema v21 without altering any of the 35 Room v20 tables, indices, or FTS4 triggers.
 * Keeping this no-op downgrade prevents Room from crashing when a user switches back from the
 * v2 shell while preserving `app_settings` and all v20 data untouched.
 */
internal val MIGRATION_21_20: Migration = object : Migration(21, 20) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // Non-destructive no-op: keep app_settings and all v20 tables/triggers intact.
    }
}
