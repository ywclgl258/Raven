package com.raven.app.core.database

import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import com.raven.app.core.model.Shelf

internal val watchLaterSeedCallback = object : RoomDatabase.Callback() {
    override fun onCreate(db: SupportSQLiteDatabase) {
        super.onCreate(db)
        LibrarySearchIndex.installTriggers(db)
        val now = System.currentTimeMillis()
        val seed = nativeSchemaStatements(0, RavenDatabase.SCHEMA_VERSION)?.single() ?: """
            INSERT OR IGNORE INTO shelves
            (id, name, note, is_pinned, is_system, cover_composite_key, created_at, modified_at)
            VALUES (?, ?, '', 0, 1, NULL, ?, ?)
            """.trimIndent()
        db.execSQL(
            seed,
            arrayOf<Any>(Shelf.WATCH_LATER_ID, RavenDatabase.DEFAULT_WATCH_LATER_NAME, now, now),
        )
    }
}
