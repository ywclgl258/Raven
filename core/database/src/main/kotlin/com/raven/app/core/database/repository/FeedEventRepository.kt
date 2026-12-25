package com.raven.app.core.database.repository

import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.database.Change
import com.raven.app.core.database.DatabaseTransactionRunner
import com.raven.app.core.database.Select
import com.raven.app.core.database.dao.FeedEventDao
import com.raven.app.core.database.entity.FeedEventEntity
import com.raven.app.core.database.nativeRoom
import com.raven.app.core.database.read
import com.raven.app.core.database.write
import com.raven.app.core.database.writeBatch
import com.raven.app.core.model.FeedEvent
import com.raven.app.core.model.FeedEventKind
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Buffers locally recorded feed interactions and writes them in batches.
 *
 * Writes stay off the UI thread, incognito sites record nothing, and the log is pruned by age and
 * by row count so it can never grow without bound. Blocked works are exempt from the age window
 * because an explicit block has to keep suppressing the work. The rows are device-local and never
 * enter the encrypted backup payload.
 */
class FeedEventRepository(
    private val dao: FeedEventDao? = null,
    private val transactionRunner: DatabaseTransactionRunner,
    private val isIncognito: suspend (SiteId?) -> Boolean = { false },
    private val clock: () -> Long = System::currentTimeMillis,
    private val flushScope: CoroutineScope? = null,
    private val flushIntervalMs: Long = DEFAULT_FLUSH_INTERVAL_MS,
    private val batchSize: Int = DEFAULT_BATCH_SIZE,
    private val retentionMs: Long = DEFAULT_RETENTION_MS,
    private val maxRows: Int = DEFAULT_MAX_ROWS,
    private val maxBlockedRows: Int = DEFAULT_MAX_BLOCKED_ROWS,
    private val pruneIntervalMs: Long = DEFAULT_PRUNE_INTERVAL_MS,
) {
    private val mutex = Mutex()
    private val buffer = ArrayDeque<FeedEventEntity>()
    private var lastPruneAt = 0L

    init {
        flushScope?.launch {
            while (isActive) {
                delay(flushIntervalMs)
                try {
                    flush()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    RavenLog.w(TAG, "Unable to flush feed events", error)
                }
            }
        }
    }

    /** Buffers one interaction; returns false when the incognito policy suppressed it. */
    suspend fun record(event: FeedEvent): Boolean = recordAll(listOf(event)) > 0

    /**
     * Buffers a batch of interactions and returns how many were accepted.
     *
     * The incognito policy is evaluated once per site instead of once per event.
     */
    suspend fun recordAll(events: List<FeedEvent>): Int {
        if (events.isEmpty()) return 0
        val now = clock()
        val incognitoSites = buildSet {
            for (site in events.map { it.siteId }.distinct()) {
                if (isIncognito(site)) add(site)
            }
        }
        val accepted = events.filter { it.siteId !in incognitoSites }
        if (accepted.isEmpty()) return 0
        val shouldFlush = mutex.withLock {
            for (event in accepted) {
                buffer.addLast(
                    FeedEventEntity(
                        siteId = event.siteId.value,
                        mediaId = event.mediaId,
                        eventType = event.kind,
                        occurredAt = event.occurredAt.takeIf { it > 0L } ?: now,
                    ),
                )
            }
            buffer.size >= batchSize
        }
        if (shouldFlush) flush()
        return accepted.size
    }

    /** Writes every buffered interaction in one transaction and returns how many were written. */
    suspend fun flush(): Int {
        val pending = mutex.withLock {
            if (buffer.isEmpty()) emptyList() else buffer.toList().also { buffer.clear() }
        }
        if (pending.isNotEmpty()) {
            val written = transactionRunner.nativeRoom?.writeBatch(
                Change.AppendEvents, pending.map { arrayOf<Any?>(it.siteId, it.mediaId, it.eventType, it.occurredAt) },
            )
            if (written == null) transactionRunner { checkNotNull(dao).insertAll(pending) }
        }
        pruneIfDue()
        return pending.size
    }

    /**
     * Rolling cleanup: drops expired rows and caps the total row count.
     *
     * Blocked works keep their own row budget so an explicit block survives the age window.
     */
    suspend fun prune(): Int = transactionRunner {
        val cutoff = clock() - retentionMs
        val block = FeedEventKind.BLOCK
        val expired = transactionRunner.write(Change.ExpireEvents, block, cutoff) ?: checkNotNull(dao).deleteOlderThan(cutoff, block)
        val extra = transactionRunner.write(Change.PruneEvents, block, maxRows) ?: checkNotNull(dao).deleteBeyondKeep(maxRows, block)
        val blocks = transactionRunner.write(Change.PruneBlocks, block, maxBlockedRows)
            ?: checkNotNull(dao).deleteBlockedBeyondKeep(maxBlockedRows, block)
        expired + extra + blocks
    }

    /** Composite `siteId:mediaId` keys of the works exposed since [since], for exposure dedup. */
    suspend fun exposedKeys(since: Long): Set<String> =
        keysSince(FeedEventKind.IMPRESSION, since)

    /** Composite `siteId:mediaId` keys of the works explicitly skipped since [since]. */
    suspend fun skippedKeys(since: Long): Set<String> =
        keysSince(FeedEventKind.SKIP, since)

    /** Composite `siteId:mediaId` keys of the works merely scrolled past since [since]. */
    suspend fun passedKeys(since: Long): Set<String> =
        keysSince(FeedEventKind.PASS, since)

    /** Composite `siteId:mediaId` keys of every work the user blocked; these never expire. */
    suspend fun blockedKeys(): Set<String> =
        transactionRunner.read(Select.EventKeys, FeedEventKind.BLOCK, native = { eventKeys(it) }) {
            checkNotNull(dao).keysOfType(FeedEventKind.BLOCK)
        }.toSet()

    private suspend fun keysSince(kind: String, since: Long): Set<String> =
        transactionRunner.read(Select.EventKeysSince, kind, since, native = { eventKeys(it) }) {
            checkNotNull(dao).keysOfTypeSince(kind, since)
        }.toSet()

    /** Clears every block so previously suppressed works can be recommended again. */
    suspend fun unblockAll(): Int = transactionRunner {
        transactionRunner.write(Change.Unblock, FeedEventKind.BLOCK) ?: checkNotNull(dao).deleteAllOfType(FeedEventKind.BLOCK)
    }

    /** Number of rows currently stored. */
    suspend fun count(): Int = transactionRunner.read(Select.EventCount, native = { eventCount(it) }) {
        checkNotNull(dao).count()
    }

    private suspend fun pruneIfDue() {
        val now = clock()
        val due = mutex.withLock {
            val never = lastPruneAt == 0L
            if (!never && now - lastPruneAt < pruneIntervalMs) false else { lastPruneAt = now; true }
        }
        if (due) prune()
    }

    companion object {
        private const val TAG = "FeedEventRepository"
        const val DEFAULT_FLUSH_INTERVAL_MS: Long = 30L * 1000L
        const val DEFAULT_BATCH_SIZE: Int = 64
        const val DEFAULT_RETENTION_MS: Long = 30L * 24L * 60L * 60L * 1000L
        const val DEFAULT_MAX_ROWS: Int = 50_000
        const val DEFAULT_MAX_BLOCKED_ROWS: Int = 2_000
        const val DEFAULT_PRUNE_INTERVAL_MS: Long = 60L * 60L * 1000L
    }
}
