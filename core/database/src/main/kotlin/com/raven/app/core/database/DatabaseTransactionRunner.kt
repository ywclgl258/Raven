package com.raven.app.core.database

import androidx.room.withTransaction

/**
 * Abstraction over Room `withTransaction` so repository atomic mutations and backup restores
 * run in a real SQLite transaction on Android while staying 100% JVM unit-testable.
 */
interface DatabaseTransactionRunner {
    suspend operator fun <R> invoke(block: suspend () -> R): R

    /**
     * Runs a bulk mutation inside a single transaction with FTS4 triggers temporarily suspended,
     * then rebuilds `library_search_fts` and reinstalls triggers before commit.
     * Test fakes inherit the default delegation to [invoke].
     */
    suspend fun <R> runWithoutFtsTriggers(block: suspend () -> R): R = invoke(block)
}

class RoomTransactionRunner(
    private val database: RavenDatabase,
) : DatabaseTransactionRunner {
    override suspend fun <R> invoke(block: suspend () -> R): R =
        database.withTransaction(block)

    override suspend fun <R> runWithoutFtsTriggers(block: suspend () -> R): R =
        database.withTransaction {
            val db = database.openHelper.writableDatabase
            LibrarySearchIndex.dropTriggers(db)
            try {
                val result = block()
                LibrarySearchIndex.rebuildIndex(db)
                result
            } finally {
                LibrarySearchIndex.installTriggers(db)
            }
        }
}
