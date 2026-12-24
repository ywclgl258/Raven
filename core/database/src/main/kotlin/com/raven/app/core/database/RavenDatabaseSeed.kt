package com.raven.app.core.database

import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import com.raven.app.core.model.Shelf

private const val SEED_SHELF_SQL = """INSERT OR IGNORE INTO shelves
(id, name, note, is_pinned, is_system, cover_composite_key, created_at, modified_at)
VALUES (?, ?, '', 0, 1, NULL, ?, ?)"""

internal val watchLaterSeedCallback = object : RoomDatabase.Callback() {
    override fun onCreate(db: SupportSQLiteDatabase) {
        super.onCreate(db)
        LibrarySearchIndex.installTriggers(db)
        val now = System.currentTimeMillis()
        val seed = nativeSchemaStatements(0, RavenDatabase.SCHEMA_VERSION)?.single() ?: SEED_SHELF_SQL
        db.execSQL(
            seed,
            arrayOf<Any>(Shelf.WATCH_LATER_ID, RavenDatabase.DEFAULT_WATCH_LATER_NAME, now, now),
        )
    }
}

/**
 * P4 cutover bootstrap: [watchLaterSeedCallback] is a [RoomDatabase.Callback], so it is a
 * Room write entry. Cutover builds do not register that callback; they run the same native
 * FTS trigger install and default-shelf seed on the Rust-owned connection instead. Both
 * steps are idempotent (`CREATE TRIGGER IF NOT EXISTS` / `INSERT OR IGNORE`), so a partial
 * bootstrap is completed by the next startup without duplicating rows or triggers.
 */
internal fun seedCutoverDatabase(connection: NativeSqliteConnection) {
    val triggers = checkNotNull(LibrarySearchIndex.nativeStatements(LibrarySearchIndex.Batch.INSTALL)) {
        "native FTS trigger batch unavailable after cutover"
    }
    triggers.forEach { connection.execute(it) }
    val seed = checkNotNull(nativeSchemaStatements(0, RavenDatabase.SCHEMA_VERSION)?.single()) {
        "native default shelf seed unavailable after cutover"
    }
    val now = System.currentTimeMillis()
    connection.execute(
        seed,
        listOf(Shelf.WATCH_LATER_ID, RavenDatabase.DEFAULT_WATCH_LATER_NAME, now, now),
    )
}
