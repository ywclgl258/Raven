package com.raven.app.core.database.repository

import androidx.sqlite.db.SimpleSQLiteQuery
import com.raven.app.core.common.RustParsers
import com.raven.app.core.database.Change
import com.raven.app.core.database.DatabaseTransactionRunner
import com.raven.app.core.database.RustConnectionTransactionRunner
import com.raven.app.core.database.Select
import com.raven.app.core.database.dao.ReadingSessionAggregateRow
import com.raven.app.core.database.dao.ReadingSessionDailyRow
import com.raven.app.core.database.dao.ReadingSessionDao
import com.raven.app.core.database.dao.RoomReadingSessionDao
import com.raven.app.core.database.insert
import com.raven.app.core.database.mapper.sessionRows
import com.raven.app.core.database.mapper.toDomain
import com.raven.app.core.database.nativeRoom
import com.raven.app.core.database.read
import com.raven.app.core.database.write
import com.raven.app.core.database.writeBatch
import com.raven.app.core.model.ReadingSession
import com.raven.app.core.model.ReadingTimeStat
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * Reading-time sessions shared by comic and novel readers. Incognito sites record nothing, so
 * private sessions never enter statistics or backups.
 */
class ReadingSessionRepository(
    private val dao: ReadingSessionDao? = null,
    private val transactionRunner: DatabaseTransactionRunner? = null,
    private val isIncognito: suspend (SiteId) -> Boolean = { false },
) {
    suspend fun record(
        siteId: SiteId,
        mediaId: String,
        mediaTitle: String,
        mediaKind: String,
        startedAt: Long,
        durationMs: Long,
        pagesRead: Int = 0,
        bypassIncognito: Boolean = false,
    ): Long {
        if (durationMs <= 0L || (!bypassIncognito && isIncognito(siteId))) return 0L
        val session = ReadingSession(
            siteId = siteId,
            mediaId = mediaId,
            mediaKind = mediaKind,
            mediaTitle = mediaTitle,
            startedAt = startedAt,
            durationMs = durationMs,
            pagesRead = pagesRead,
        )
        val row = listOf(session).sessionRows().single()
        return transactionRunner.insert(Change.SaveSession, row.arguments()) ?: checkNotNull(dao).insert(row)
    }

    /** Total reading time, optionally restricted to one `ReadingSessionKind` (`null` = all kinds). */
    fun totalDurationMs(kind: String? = null): Flow<Long> {
        val sql = statsSql(86, kind)
        val args = if (kind == null) emptyList() else listOf<Any?>(kind)
        val runner = transactionRunner
        if (runner is RustConnectionTransactionRunner && sql != null) {
            return runner.observeTables(setOf("reading_sessions")) {
                val rows = runner.readLocked { it.query(sql, args) }
                (rows.firstOrNull()?.firstOrNull() as? Number)?.toLong() ?: 0L
            }
        }
        if (dao !is RoomReadingSessionDao || sql == null) return checkNotNull(dao).observeTotalDurationMs(kind)
        return dao.observeTotal(SimpleSQLiteQuery(sql, args.toTypedArray()))
    }

    /** Top works by accumulated time; titles come from the latest non-blank session snapshot. */
    fun topBooks(kind: String? = null, limit: Int = DEFAULT_TOP_BOOKS, since: Long = 0L): Flow<List<ReadingTimeStat>> =
        topBookRows(kind, limit, since).map { rows ->
            rows.map { row ->
                ReadingTimeStat(
                    siteId = SiteId.of(row.siteId),
                    mediaId = row.mediaId,
                    mediaTitle = row.mediaTitle,
                    totalDurationMs = row.totalDurationMs,
                )
            }
        }

    private fun topBookRows(kind: String?, limit: Int, since: Long): Flow<List<ReadingSessionAggregateRow>> {
        val sql = statsSql(87, kind)
        // The title and aggregate have identical kind and time-window filters.
        val args = if (kind == null) listOf<Any?>(since, since, limit.toLong()) else listOf<Any?>(kind, since, kind, since, limit.toLong())
        val runner = transactionRunner
        if (runner is RustConnectionTransactionRunner && sql != null) {
            return runner.observeTables(setOf("reading_sessions")) {
                runner.readLocked { it.query(sql, args) }.map { row ->
                    ReadingSessionAggregateRow(
                        siteId = row[0] as String,
                        mediaId = row[1] as String,
                        totalDurationMs = (row[2] as Number).toLong(),
                        mediaTitle = row[3] as String,
                    )
                }
            }
        }
        if (dao !is RoomReadingSessionDao || sql == null) return checkNotNull(dao).observeTopBooks(kind, limit, since)
        val roomArgs = if (kind == null) arrayOf<Any>(since, since, limit) else arrayOf<Any>(kind, since, kind, since, limit)
        return dao.observeTop(SimpleSQLiteQuery(sql, roomArgs))
    }

    private fun statsSql(operation: Int, kind: String?): String? {
        if (transactionRunner !is RustConnectionTransactionRunner && dao !is RoomReadingSessionDao) return null
        return RustParsers.request(operation, { int(if (kind == null) 0 else 1) }) { text() }
    }

    /** Per-work daily reading rows (comic/novel only); callers apply visibility before charting. */
    fun dailyReading(since: Long = 0L, dayMillis: Long = 86_400_000L): Flow<List<ReadingSessionDailyRow>> {
        val sql = statsSql(88, null)
        val runner = transactionRunner
        if (runner is RustConnectionTransactionRunner && sql != null) {
            return runner.observeTables(setOf("reading_sessions")) {
                runner.readLocked { it.query(sql, listOf(dayMillis, dayMillis, since)) }.map { row ->
                    ReadingSessionDailyRow(
                        siteId = row[0] as String,
                        mediaId = row[1] as String,
                        mediaKind = row[2] as String,
                        dayStartMs = (row[3] as Number).toLong(),
                        durationMs = (row[4] as Number).toLong(),
                        pagesRead = (row[5] as Number).toInt(),
                    )
                }
            }
        }
        if (dao !is RoomReadingSessionDao || sql == null) return checkNotNull(dao).observeDailyReading(since, dayMillis)
        return dao.observeDaily(SimpleSQLiteQuery(sql, arrayOf<Any>(dayMillis, dayMillis, since)))
    }

    /** Export path: all sessions for the encrypted backup. */
    suspend fun getAllRows(): List<ReadingSession> =
        transactionRunner.read(Select.Sessions, native = { loadReadingSession(it) }) { checkNotNull(dao).getAll() }.map { it.toDomain() }

    suspend fun replaceAllRows(rows: List<ReadingSession>) {
        val entities = rows.sessionRows()
        transactionRunner.nativeRoom?.writeBatch(Change.SaveSession, entities.map { it.arguments() })
            ?: checkNotNull(dao).upsertAll(entities)
    }

    suspend fun deleteAll() {
        transactionRunner.write(Change.ClearSessions) ?: checkNotNull(dao).deleteAll()
    }

    companion object {
        const val DEFAULT_TOP_BOOKS: Int = 10
    }
}
