package com.raven.app.core.database

import androidx.annotation.Keep
import com.raven.app.core.common.log.RavenLog
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.CoroutineContext

/**
 * One synchronous borrower of Room's own SupportSQLiteDatabase. Room's transaction
 * entry points also synchronize invalidation triggers and notify Flow collectors.
 * No handle crosses a thread or survives the call to database/transaction.rs.
 */
@Keep
@Suppress("DEPRECATION", "unused")
internal class NativeRoomTransaction<R>(
    private val database: RavenDatabase,
    private val context: CoroutineContext,
    private val block: (CoroutineContext) -> R,
) {
    private var started = false
    private var open = false
    private var result: Result<R>? = null

    private external fun transactionV1(bulk: Boolean): Boolean

    private fun begin() {
        started = true
        context.ensureActive()
        database.beginTransaction()
        open = true
    }

    private fun execute(sql: String) {
        context.ensureActive()
        database.openHelper.writableDatabase.execSQL(sql)
    }

    private fun work() {
        context.ensureActive()
        result = Result.success(block(context))
    }

    private fun successful() {
        context.ensureActive()
        checkNotNull(result)
        database.setTransactionSuccessful()
    }

    private fun end() {
        check(open)
        open = false
        database.endTransaction()
    }

    /** Null means an older optional library lacked this entry point, before any work. */
    fun run(bulk: Boolean): Result<R>? {
        try {
            check(transactionV1(bulk) && !open) { "Native transaction did not finish" }
            return checkNotNull(result)
        } catch (failure: Throwable) {
            if (!started && failure is UnsatisfiedLinkError) {
                RavenLog.w("NativeRoomTransaction", "Native transaction entry point unavailable", failure)
                return null
            }
            // Last resort if JNI itself failed between begin and end (including panic).
            if (open) {
                try {
                    end()
                } catch (cleanup: Throwable) {
                    failure.addSuppressed(cleanup)
                }
            }
            throw failure
        }
    }
}
