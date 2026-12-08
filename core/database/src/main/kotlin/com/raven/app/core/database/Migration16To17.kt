package com.raven.app.core.database

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * v16 → v17: align query indexes with the actual ORDER BY clauses.
 *
 * `LibraryQueryDao.observeDownloadCatalogRows()` orders by
 * `status, priority, created_at`, and `FavoriteDao.observeBySiteAndKind()` filters by
 * `(site_id, kind)` then orders by `added_at DESC`. The previous indexes covered
 * `updated_at` / `kind, added_at` only, so those queries fell back to a temp B-tree sort.
 */
internal val MIGRATION_16_17: Migration = object : Migration(16, 17) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_download_items_status_priority_created_at` " +
                "ON `download_items` (`status` ASC, `priority` DESC, `created_at` DESC)",
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_favorites_site_id_kind_added_at` " +
                "ON `favorites` (`site_id` ASC, `kind` ASC, `added_at` DESC)",
        )
    }
}
