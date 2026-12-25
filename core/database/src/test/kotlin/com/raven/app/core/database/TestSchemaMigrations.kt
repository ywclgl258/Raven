package com.raven.app.core.database

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/** Test-only Room migrations backed by Rust op 507 for migration comparison tests. */
internal class TestSchemaMigration(startVersion: Int, endVersion: Int) : Migration(startVersion, endVersion) {
    override fun migrate(db: SupportSQLiteDatabase) {
        val statements = checkNotNull(nativeSchemaStatements(startVersion, endVersion)) {
            "Rust schema migration ($startVersion->$endVersion, op 507) unavailable"
        }
        statements.forEach(db::execSQL)
    }
}

internal val MIGRATION_8_9: Migration = TestSchemaMigration(8, 9)
internal val MIGRATION_9_10: Migration = TestSchemaMigration(9, 10)
internal val MIGRATION_10_11: Migration = TestSchemaMigration(10, 11)
internal val MIGRATION_11_12: Migration = TestSchemaMigration(11, 12)

internal val TEST_ALL_MIGRATIONS: Array<Migration> = Array(RavenDatabase.SCHEMA_VERSION - 1) { index ->
    TestSchemaMigration(index + 1, index + 2)
}
