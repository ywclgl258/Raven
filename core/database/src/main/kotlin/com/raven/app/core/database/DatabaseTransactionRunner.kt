package com.raven.app.core.database

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.DefaultAppDispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext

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

/**
 * P4 step 3 cutover: a [DatabaseTransactionRunner] whose native mutations run on the Rust-owned
 * SQLite connection ([NativeSqliteConnection], ops 550/551/552) instead of Room — repository
 * writes through it perform zero JVM/Room write attempts.
 *
 * Serialization and transaction membership are tracked in the coroutine context rather than by
 * threads: a [Mutex] makes concurrent `invoke` calls (including nested ones on another
 * dispatcher) wait for the active transaction, and [IN_TRANSACTION] marks the *store* as a
 * coroutine context element, so an independent coroutine running on the same thread while the
 * transaction suspends is never mistaken for a nested call and its write cannot be rolled back
 * together with the transaction. Only the active transaction coroutine may touch SQLite; the
 * connection's guard rejects foreign-thread use.
 */
class RustConnectionTransactionRunner(
    internal val connection: NativeSqliteConnection,
    private val notifier: ((List<String>) -> Unit)? = null,
    private val dispatchers: AppDispatchers = DefaultAppDispatchers(),
) : DatabaseTransactionRunner {
    private val mutex = Mutex()
    private val invalidationBus = RustTableInvalidationBus()
    internal val rustQueries: NativeQueries = RustNativeQueries(this)

    private class TransactionElement(
        override val key: CoroutineContext.Key<*>,
        val owner: RustConnectionTransactionRunner,
    ) : CoroutineContext.Element

    override suspend fun <R> invoke(block: suspend () -> R): R {
        // A nested call from the transaction's own coroutine context joins the active transaction.
        val inTransaction = currentCoroutineContext()[IN_TRANSACTION]
        if (inTransaction?.owner === this) return block()
        return mutex.withLock {
            connection.execute("BEGIN IMMEDIATE")
            try {
                val result = withContext(coroutineContext + TransactionElement(IN_TRANSACTION, this)) { block() }
                connection.execute("COMMIT")
                val dirty = connection.takeCommittedChanges()
                invalidationBus.notifyCommitted(dirty)
                notifier?.invoke(dirty)
                result
            } catch (failure: Throwable) {
                connection.execute("ROLLBACK")
                throw failure
            }
        }
    }

    /**
     * Runs a read against [connection]: re-entrant inside an active transaction of this runner
     * (sees uncommitted writes), otherwise serialized under [mutex] for linearizability.
     */
    internal suspend fun <R> readLocked(block: (NativeSqliteConnection) -> R): R {
        val inTransaction = currentCoroutineContext()[IN_TRANSACTION]
        if (inTransaction?.owner === this) return block(connection)
        return mutex.withLock { block(connection) }
    }

    /** Observes committed mutations on [tables] and re-runs [query] outside [mutex]. */
    internal fun <T> observeTables(tables: Set<String>, query: suspend () -> T): Flow<T> =
        invalidationBus.observe(tables, dispatchers, query)

    /**
     * P4 step 4 maintenance window: waits for the in-flight transaction (if any) and blocks
     * new transactions until [block] completes. Must not be called from inside a transaction
     * started by this runner — that would deadlock on the mutex.
     */
    suspend fun <R> maintenanceWindow(block: suspend () -> R): R = mutex.withLock { block() }

    private companion object {
        private val IN_TRANSACTION = object : CoroutineContext.Key<TransactionElement> {}
    }
}
