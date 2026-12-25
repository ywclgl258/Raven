package com.raven.app.core.database

import com.raven.app.core.model.Shelf

/**
 * P4 cutover bootstrap: runs the native FTS trigger install and default-shelf seed directly on
 * the Rust-owned connection. Both steps are idempotent (`CREATE TRIGGER IF NOT EXISTS` /
 * `INSERT OR IGNORE`), so a partial bootstrap is completed by the next startup without
 * duplicating rows or triggers.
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
