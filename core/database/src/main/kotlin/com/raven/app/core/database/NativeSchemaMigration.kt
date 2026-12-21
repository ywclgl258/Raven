package com.raven.app.core.database

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.raven.app.core.common.RustParsers

// Entry zero is the fresh-install seed. Entries 1..19 are the full ordered batches,
// including trigger installation and FTS backfills in versions 8..11.
private val statementCounts = intArrayOf(1, 6, 2, 2, 2, 2, 4, 2, 56, 12, 112, 10, 1, 7, 1, 3, 2, 9, 3, 1)

internal fun nativeSchemaStatements(from: Int, to: Int): List<String>? = RustParsers.request(507, {
    int(from)
    int(to)
}) {
    val count = int()
    require(statementCounts.getOrNull(from) == count)
    List(count) {
        text().also { sql ->
            require(sql.isNotBlank() && sql.count { it == '?' } == if (from == 0) 4 else 0)
        }
    }
}

/** Room owns the connection and the upgrade transaction. Never retry partially executed DDL. */
internal class NativeSchemaMigration(internal val fallback: Migration) :
    Migration(fallback.startVersion, fallback.endVersion) {
    override fun migrate(db: SupportSQLiteDatabase) {
        val statements = nativeSchemaStatements(startVersion, endVersion) ?: return fallback.migrate(db)
        statements.forEach { db.execSQL(it) }
    }
}
