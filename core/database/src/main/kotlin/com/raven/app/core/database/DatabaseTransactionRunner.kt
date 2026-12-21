package com.raven.app.core.database

import androidx.room.withTransaction
import com.raven.app.core.common.RustParsers
import kotlinx.coroutines.runBlocking
import kotlin.coroutines.ContinuationInterceptor
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn

/**
 * Atomic repository mutations and bulk restores, with an injectable runner for JVM tests.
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
    internal val database: RavenDatabase,
) : DatabaseTransactionRunner {
    override suspend fun <R> invoke(block: suspend () -> R): R =
        transaction(bulk = false, block)

    override suspend fun <R> runWithoutFtsTriggers(block: suspend () -> R): R =
        transaction(bulk = true, block)

    private suspend fun <R> transaction(bulk: Boolean, block: suspend () -> R): R {
        if (RustParsers.available) {
            val result = onWriter(bulk) { context ->
                // SQLite is thread-bound. Pump suspended DAO continuations on this Room
                // worker for the lifetime of the synchronous JNI call, retaining the job.
                runBlocking(context.minusKey(ContinuationInterceptor)) { block() }
            }
            if (result != null) return result.getOrThrow()
        }
        if (!bulk) return database.withTransaction(block)
        return database.withTransaction {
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

    internal suspend fun <R> onWriter(bulk: Boolean, block: (CoroutineContext) -> R): Result<R>? =
        suspendCoroutineUninterceptedOrReturn { continuation ->
            RoomWriterContext.run(database, { context ->
                NativeRoomTransaction(database, context, block).run(bulk)
            }, continuation)
        }
}
