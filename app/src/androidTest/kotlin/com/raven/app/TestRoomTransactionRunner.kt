package com.raven.app

import androidx.room.withTransaction
import com.raven.app.core.common.RustParsers
import com.raven.app.core.database.DatabaseTransactionRunner
import com.raven.app.core.database.RavenDatabase

/** Test-only Room transaction runner kept out of production sources after P4 Room retirement. */
internal class TestRoomTransactionRunner(
    internal val database: RavenDatabase,
) : DatabaseTransactionRunner {
    override suspend fun <R> invoke(block: suspend () -> R): R =
        database.withTransaction(block)

    override suspend fun <R> runWithoutFtsTriggers(block: suspend () -> R): R =
        database.withTransaction {
            val db = database.openHelper.writableDatabase
            val drop = ftsBatch(command = 13, expected = 42)
            val rebuild = ftsBatch(command = 14, expected = 15)
            val install = ftsBatch(command = 12, expected = 42)
            drop.forEach(db::execSQL)
            try {
                val result = block()
                rebuild.forEach(db::execSQL)
                result
            } finally {
                install.forEach(db::execSQL)
            }
        }

    private fun ftsBatch(command: Int, expected: Int): List<String> = checkNotNull(
        RustParsers.request(50, { int(command) }) {
            require(int() == expected)
            List(expected) { text().also { require(it.isNotBlank()) } }
        },
    ) { "Rust FTS batch $command (op 50) unavailable" }
}
