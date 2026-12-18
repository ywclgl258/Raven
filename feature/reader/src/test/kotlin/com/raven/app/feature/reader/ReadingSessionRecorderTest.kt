package com.raven.app.feature.reader

import com.raven.app.core.database.dao.ReadingSessionDao
import com.raven.app.core.database.entity.ReadingSessionEntity
import com.raven.app.core.database.repository.ReadingSessionRepository
import com.raven.app.core.model.ReadingSessionKind
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ReadingSessionRecorderTest {
    @Test
    fun pauseAndDisposeFlushOneIntervalWithOriginalBook() = runTest {
        val rows = mutableListOf<ReadingSessionEntity>()
        val dao = object : ReadingSessionDao {
            override suspend fun insert(entity: ReadingSessionEntity): Long {
                rows.add(entity)
                return rows.size.toLong()
            }

            override fun observeTotalDurationMs(kind: String?) = error("Unexpected query")
            override fun observeTopBooks(kind: String?, limit: Int, since: Long) = error("Unexpected query")
            override fun observeDailyReading(kind: String?, since: Long, dayMillis: Long) = error("Unexpected query")
            override suspend fun getAll() = rows.toList()
            override suspend fun upsertAll(entities: List<ReadingSessionEntity>) = error("Unexpected write")
            override suspend fun deleteAll() = error("Unexpected delete")
        }
        var now = 1_000L
        var book = "first"
        val recorder = ReadingSessionRecorder(
            backgroundScope, ReadingSessionRepository(dao), SiteId.MANGACOPY, ReadingSessionKind.COMIC,
            { book }, { "Title $book" }, COMIC_SESSION_FLUSH_INTERVAL_MS, { now },
        )
        recorder.stop()
        recorder.start()
        recorder.onPageRead()
        now += 10_000
        recorder.stop()
        book = "next"
        now += 2_000
        recorder.stop()
        runCurrent()

        val row = rows.single()
        assertEquals("first", row.mediaId)
        assertEquals("Title first", row.mediaTitle)
        assertEquals(10_000L, row.durationMs)
        assertEquals(1, row.pagesRead)
    }
}
