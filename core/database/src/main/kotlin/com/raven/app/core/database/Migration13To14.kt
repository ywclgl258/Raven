package com.raven.app.core.database

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/** v13 → v14: favorites folders (many-to-many) + per-work author-tag overrides + tag-cache authors. */
internal val MIGRATION_13_14: Migration = object : Migration(13, 14) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `favorite_folders` (" +
                "`id` TEXT NOT NULL, `name` TEXT NOT NULL, `position` INTEGER NOT NULL, " +
                "`created_at` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL, " +
                "PRIMARY KEY(`id`))",
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_favorite_folders_position` ON `favorite_folders` (`position`)")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `favorite_folder_items` (" +
                "`folder_id` TEXT NOT NULL, `site_id` TEXT NOT NULL, `kind` TEXT NOT NULL, " +
                "`target_id` TEXT NOT NULL, `added_at` INTEGER NOT NULL, " +
                "PRIMARY KEY(`folder_id`, `site_id`, `kind`, `target_id`), " +
                "FOREIGN KEY(`folder_id`) REFERENCES `favorite_folders`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE, " +
                "FOREIGN KEY(`site_id`, `kind`, `target_id`) REFERENCES `favorites`(`site_id`, `kind`, `target_id`) " +
                "ON UPDATE NO ACTION ON DELETE CASCADE)",
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_favorite_folder_items_site_id_kind_target_id` " +
                "ON `favorite_folder_items` (`site_id`, `kind`, `target_id`)",
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_favorite_folder_items_folder_id` ON `favorite_folder_items` (`folder_id`)")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `media_author_overrides` (" +
                "`site_id` TEXT NOT NULL, `media_id` TEXT NOT NULL, " +
                "`authors_json` TEXT NOT NULL DEFAULT '[]', `updated_at` INTEGER NOT NULL, " +
                "PRIMARY KEY(`site_id`, `media_id`))",
        )
        db.execSQL("ALTER TABLE `media_tag_cache` ADD COLUMN `authors_json` TEXT NOT NULL DEFAULT '[]'")
    }
}
