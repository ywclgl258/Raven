package com.raven.app.core.database

import android.content.Context
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.room.withTransaction
import androidx.sqlite.db.SupportSQLiteDatabase
import com.raven.app.core.model.Shelf

/** Test-only Room builder, migrations, and transaction runner for compatibility/rollback androidTests. */
internal class TestSchemaMigration(startVersion: Int, endVersion: Int) : Migration(startVersion, endVersion) {
    override fun migrate(db: SupportSQLiteDatabase) {
        val statements = checkNotNull(nativeSchemaStatements(startVersion, endVersion)) {
            "Rust schema migration ($startVersion->$endVersion, op 507) unavailable"
        }
        statements.forEach(db::execSQL)
    }
}

internal val MIGRATION_8_9: Migration = TestSchemaMigration(8, 9)
internal val MIGRATION_13_14: Migration = TestSchemaMigration(13, 14)
internal val MIGRATION_16_17: Migration = TestSchemaMigration(16, 17)
internal val MIGRATION_17_18: Migration = TestSchemaMigration(17, 18)
internal val MIGRATION_18_19: Migration = TestSchemaMigration(18, 19)
internal val MIGRATION_19_20: Migration = TestSchemaMigration(19, 20)

internal val TEST_ALL_MIGRATIONS: Array<Migration> = Array(RavenDatabase.SCHEMA_VERSION - 1) { index ->
    TestSchemaMigration(index + 1, index + 2)
}

internal fun installTestTriggers(db: SupportSQLiteDatabase) {
    val statements = checkNotNull(LibrarySearchIndex.nativeStatements(LibrarySearchIndex.Batch.INSTALL)) {
        "Rust FTS batch INSTALL (op 50) unavailable"
    }
    statements.forEach(db::execSQL)
}

internal val testWatchLaterSeedCallback = object : RoomDatabase.Callback() {
    override fun onCreate(db: SupportSQLiteDatabase) {
        super.onCreate(db)
        installTestTriggers(db)
        val now = System.currentTimeMillis()
        val seed = checkNotNull(nativeSchemaStatements(0, RavenDatabase.SCHEMA_VERSION)?.single()) {
            "Rust default shelf seed (op 507) unavailable"
        }
        db.execSQL(
            seed,
            arrayOf<Any>(Shelf.WATCH_LATER_ID, RavenDatabase.DEFAULT_WATCH_LATER_NAME, now, now),
        )
    }
}

internal fun buildTestRavenDatabase(
    context: Context,
    databaseName: String,
    seedWithRoomCallback: Boolean = true,
): RavenDatabase = Room.databaseBuilder(
    context.applicationContext,
    RavenDatabase::class.java,
    databaseName,
)
    .addMigrations(*TEST_ALL_MIGRATIONS)
    .apply { if (seedWithRoomCallback) addCallback(testWatchLaterSeedCallback) }
    .build()

internal class TestRoomTransactionRunner(
    internal val database: RavenDatabase,
) : DatabaseTransactionRunner {
    override suspend fun <R> invoke(block: suspend () -> R): R =
        database.withTransaction(block)

    override suspend fun <R> runWithoutFtsTriggers(block: suspend () -> R): R =
        database.withTransaction {
            val db = database.openHelper.writableDatabase
            val drop = checkNotNull(LibrarySearchIndex.nativeStatements(LibrarySearchIndex.Batch.DROP))
            val rebuild = checkNotNull(LibrarySearchIndex.nativeStatements(LibrarySearchIndex.Batch.REBUILD))
            val install = checkNotNull(LibrarySearchIndex.nativeStatements(LibrarySearchIndex.Batch.INSTALL))
            drop.forEach(db::execSQL)
            try {
                val result = block()
                rebuild.forEach(db::execSQL)
                result
            } finally {
                install.forEach(db::execSQL)
            }
        }
}
