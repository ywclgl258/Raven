package com.raven.app.core.database

import androidx.sqlite.db.SupportSQLiteDatabase
import com.raven.app.core.common.RustParsers

internal object LibrarySearchIndex {
    // Decode the entire command list before executing any SQL. After the first statement
    // the caller's Room transaction is the sole recovery boundary, never retry in Kotlin.
    internal enum class Batch(val command: Int, val statements: Int) {
        FROM_8(8, 53), FROM_9(9, 3), FROM_10(10, 101), FROM_11(11, 8),
        INSTALL(12, 42), DROP(13, 42), REBUILD(14, 15),
    }

    internal fun nativeStatements(batch: Batch): List<String>? = RustParsers.request(50, {
        int(batch.command)
    }) {
        require(int() == batch.statements)
        List(batch.statements) { text().also { require(it.isNotBlank()) } }
    }

    private fun execute(db: SupportSQLiteDatabase, batch: Batch) {
        val statements = checkNotNull(nativeStatements(batch)) {
            "Rust FTS batch ${batch.name} (op 50) unavailable"
        }
        statements.forEach(db::execSQL)
    }

    fun migrateFrom8(db: SupportSQLiteDatabase) = execute(db, Batch.FROM_8)
    fun migrateFrom9(db: SupportSQLiteDatabase) = execute(db, Batch.FROM_9)
    fun migrateFrom10(db: SupportSQLiteDatabase) = execute(db, Batch.FROM_10)
    fun migrateFrom11(db: SupportSQLiteDatabase) = execute(db, Batch.FROM_11)
    fun installTriggers(db: SupportSQLiteDatabase) = execute(db, Batch.INSTALL)
    fun dropTriggers(db: SupportSQLiteDatabase) = execute(db, Batch.DROP)
    fun rebuildIndex(db: SupportSQLiteDatabase) = execute(db, Batch.REBUILD)
}
