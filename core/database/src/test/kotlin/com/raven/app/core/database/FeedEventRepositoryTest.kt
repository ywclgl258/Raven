package com.raven.app.core.database

import com.raven.app.core.database.repository.FeedEventRepository
import com.raven.app.core.model.FeedEvent
import com.raven.app.core.model.FeedEventKind
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FeedEventRepositoryTest {
    private val dao = FakeFeedEventDao()
    private var now = 1_000L

    private fun repository(
        isIncognito: suspend (SiteId?) -> Boolean = { false },
        batchSize: Int = 64,
        retentionMs: Long = FeedEventRepository.DEFAULT_RETENTION_MS,
        maxRows: Int = FeedEventRepository.DEFAULT_MAX_ROWS,
        maxBlockedRows: Int = FeedEventRepository.DEFAULT_MAX_BLOCKED_ROWS,
        pruneIntervalMs: Long = FeedEventRepository.DEFAULT_PRUNE_INTERVAL_MS,
    ) = FeedEventRepository(
        dao = dao,
        transactionRunner = DirectTransactionRunner,
        isIncognito = isIncognito,
        clock = { now },
        batchSize = batchSize,
        retentionMs = retentionMs,
        maxRows = maxRows,
        maxBlockedRows = maxBlockedRows,
        pruneIntervalMs = pruneIntervalMs,
    )

    @Test
    fun `buffered events are written in one batch on flush`() = runTest {
        val repository = repository()

        assertTrue(repository.record(FeedEvent(SiteId.R34V, "a")))
        assertTrue(repository.record(FeedEvent(SiteId.R34V, "b")))
        assertEquals(0, dao.rows.size)

        assertEquals(2, repository.flush())
        assertEquals(2, dao.rows.size)
        assertEquals(1, dao.insertCallCount)
    }

    @Test
    fun `a full batch is flushed without an explicit flush call`() = runTest {
        val repository = repository(batchSize = 2)

        repository.record(FeedEvent(SiteId.R34V, "a"))
        repository.record(FeedEvent(SiteId.R34V, "b"))

        assertEquals(2, dao.rows.size)
        assertEquals(1, dao.insertCallCount)
    }

    @Test
    fun `incognito sites record nothing`() = runTest {
        val repository = repository(isIncognito = { siteId -> siteId == SiteId.R34V })

        assertFalse(repository.record(FeedEvent(SiteId.R34V, "a")))
        assertTrue(repository.record(FeedEvent(SiteId.NHENTAI, "b")))
        assertEquals(1, repository.recordAll(listOf(FeedEvent(SiteId.R34V, "c"), FeedEvent(SiteId.NHENTAI, "d"))))

        repository.flush()
        assertEquals(listOf("nhentai:b", "nhentai:d"), dao.rows.map { it.siteId + ":" + it.mediaId })
    }

    @Test
    fun `the first flush prunes expired rows and caps the stored row count`() = runTest {
        val repository = repository(retentionMs = 100L, maxRows = 2)
        now = 1_000L
        repository.record(FeedEvent(SiteId.R34V, "old", occurredAt = 1L))
        repository.record(FeedEvent(SiteId.R34V, "new", occurredAt = 900L))
        repository.record(FeedEvent(SiteId.R34V, "newer", occurredAt = 950L))

        repository.flush()

        assertEquals(listOf("new", "newer"), dao.rows.map { it.mediaId })
    }

    @Test
    fun `prune keeps only the newest rows inside the retention window`() = runTest {
        val repository = repository(retentionMs = 10_000L, maxRows = 2)
        now = 1_000L
        repository.record(FeedEvent(SiteId.R34V, "a", occurredAt = 100L))
        repository.record(FeedEvent(SiteId.R34V, "b", occurredAt = 200L))
        repository.record(FeedEvent(SiteId.R34V, "c", occurredAt = 300L))

        repository.flush()

        assertEquals(listOf("b", "c"), dao.rows.map { it.mediaId })
    }

    @Test
    fun `later flushes stay throttled until the prune interval elapses`() = runTest {
        val repository = repository(retentionMs = 10_000L, maxRows = 10, pruneIntervalMs = 60_000L)
        now = 1_000L
        repository.record(FeedEvent(SiteId.R34V, "kept", occurredAt = 900L))
        repository.flush()
        assertEquals(listOf("kept"), dao.rows.map { it.mediaId })

        now = 2_000L
        repository.record(FeedEvent(SiteId.R34V, "extra", occurredAt = 1_900L))
        repository.flush()
        assertEquals(listOf("kept", "extra"), dao.rows.map { it.mediaId })

        now = 120_000L
        repository.record(FeedEvent(SiteId.R34V, "later", occurredAt = 119_000L))
        repository.flush()
        assertEquals(listOf("later"), dao.rows.map { it.mediaId })
    }

    @Test
    fun `exposed keys only report impressions inside the window`() = runTest {
        val repository = repository()
        repository.record(FeedEvent(SiteId.R34V, "old", occurredAt = 100L))
        repository.record(FeedEvent(SiteId.R34V, "recent", occurredAt = 900L))
        repository.flush()

        assertEquals(setOf("r34v:recent"), repository.exposedKeys(since = 500L))
        assertEquals(setOf("r34v:old", "r34v:recent"), repository.exposedKeys(since = 0L))
    }

    @Test
    fun `skipped and passed keys report their own kinds only`() = runTest {
        val repository = repository()
        repository.record(FeedEvent(SiteId.R34V, "skip-old", kind = FeedEventKind.SKIP, occurredAt = 100L))
        repository.record(FeedEvent(SiteId.R34V, "skip", kind = FeedEventKind.SKIP, occurredAt = 900L))
        repository.record(FeedEvent(SiteId.R34V, "pass", kind = FeedEventKind.PASS, occurredAt = 900L))
        repository.record(FeedEvent(SiteId.R34V, "seen", kind = FeedEventKind.IMPRESSION, occurredAt = 900L))
        repository.flush()

        assertEquals(setOf("r34v:skip"), repository.skippedKeys(since = 500L))
        assertEquals(setOf("r34v:skip-old", "r34v:skip"), repository.skippedKeys(since = 0L))
        assertEquals(setOf("r34v:pass"), repository.passedKeys(since = 500L))
    }

    @Test
    fun `blocked works survive the retention window and keep their own budget`() = runTest {
        val repository = repository(retentionMs = 100L, maxRows = 10, maxBlockedRows = 1)
        now = 1_000L
        repository.record(FeedEvent(SiteId.R34V, "old-block", kind = FeedEventKind.BLOCK, occurredAt = 1L))
        repository.record(FeedEvent(SiteId.R34V, "fresh-block", kind = FeedEventKind.BLOCK, occurredAt = 950L))
        repository.record(FeedEvent(SiteId.R34V, "seen", kind = FeedEventKind.IMPRESSION, occurredAt = 950L))

        repository.flush()

        // The oldest block leaves through the block budget, the fresh one stays despite the age window.
        assertEquals(listOf("fresh-block", "seen"), dao.rows.map { it.mediaId })
        assertEquals(setOf("r34v:fresh-block"), repository.blockedKeys())
    }

    @Test
    fun `every block can be cleared at once`() = runTest {
        val repository = repository()
        repository.record(FeedEvent(SiteId.R34V, "a", kind = FeedEventKind.BLOCK))
        repository.record(FeedEvent(SiteId.NHENTAI, "b", kind = FeedEventKind.BLOCK))
        repository.flush()
        assertEquals(setOf("r34v:a", "nhentai:b"), repository.blockedKeys())

        assertEquals(2, repository.unblockAll())
        assertEquals(emptySet<String>(), repository.blockedKeys())
    }

    @Test
    fun `clearing blocks without any block changes nothing`() = runTest {
        val repository = repository()

        assertEquals(0, repository.unblockAll())
    }

    @Test
    fun `flush writes nothing when the buffer is empty`() = runTest {
        val repository = repository()

        assertEquals(0, repository.flush())
        assertEquals(0, dao.insertCallCount)
    }

    private object DirectTransactionRunner : DatabaseTransactionRunner {
        override suspend fun <R> invoke(block: suspend () -> R): R = block()
    }
}