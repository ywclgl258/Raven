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
internal class NativeSchemaMigration(startVersion: Int, endVersion: Int) : Migration(startVersion, endVersion) {
    override fun migrate(db: SupportSQLiteDatabase) {
        val statements = checkNotNull(nativeSchemaStatements(startVersion, endVersion)) {
            "Rust schema migration ($startVersion->$endVersion, op 507) unavailable"
        }
        statements.forEach(db::execSQL)
    }
}

internal val MIGRATION_1_2: Migration = NativeSchemaMigration(1, 2)
internal val MIGRATION_2_3: Migration = NativeSchemaMigration(2, 3)
internal val MIGRATION_3_4: Migration = NativeSchemaMigration(3, 4)
internal val MIGRATION_4_5: Migration = NativeSchemaMigration(4, 5)
internal val MIGRATION_5_6: Migration = NativeSchemaMigration(5, 6)
internal val MIGRATION_6_7: Migration = NativeSchemaMigration(6, 7)
internal val MIGRATION_7_8: Migration = NativeSchemaMigration(7, 8)
internal val MIGRATION_8_9: Migration = NativeSchemaMigration(8, 9)
internal val MIGRATION_9_10: Migration = NativeSchemaMigration(9, 10)
internal val MIGRATION_10_11: Migration = NativeSchemaMigration(10, 11)
internal val MIGRATION_11_12: Migration = NativeSchemaMigration(11, 12)
internal val MIGRATION_12_13: Migration = NativeSchemaMigration(12, 13)
internal val MIGRATION_13_14: Migration = NativeSchemaMigration(13, 14)
internal val MIGRATION_14_15: Migration = NativeSchemaMigration(14, 15)
internal val MIGRATION_15_16: Migration = NativeSchemaMigration(15, 16)
internal val MIGRATION_16_17: Migration = NativeSchemaMigration(16, 17)
internal val MIGRATION_17_18: Migration = NativeSchemaMigration(17, 18)
internal val MIGRATION_18_19: Migration = NativeSchemaMigration(18, 19)
internal val MIGRATION_19_20: Migration = NativeSchemaMigration(19, 20)
