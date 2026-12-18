package com.raven.app.core.database.repository

import com.raven.app.core.database.dao.ReadingSessionDao
import com.raven.app.core.database.dao.ReadingSessionDailyRow
import com.raven.app.core.database.mapper.toDomain
import com.raven.app.core.database.mapper.toEntity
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
    private val dao: ReadingSessionDao,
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
        return dao.insert(
            ReadingSession(
                siteId = siteId,
                mediaId = mediaId,
                mediaKind = mediaKind,
                mediaTitle = mediaTitle,
                startedAt = startedAt,
                durationMs = durationMs,
                pagesRead = pagesRead,
            ).toEntity(),
        )
    }

    /** Total reading time, optionally restricted to one `ReadingSessionKind` (`null` = all kinds). */
    fun totalDurationMs(kind: String? = null): Flow<Long> = dao.observeTotalDurationMs(kind)

    /** Top works by accumulated time; titles come from the latest non-blank session snapshot. */
    fun topBooks(kind: String? = null, limit: Int = DEFAULT_TOP_BOOKS, since: Long = 0L): Flow<List<ReadingTimeStat>> =
        dao.observeTopBooks(kind, limit, since).map { rows ->
            rows.map { row ->
                ReadingTimeStat(
                    siteId = SiteId.of(row.siteId),
                    mediaId = row.mediaId,
                    mediaTitle = row.mediaTitle,
                    totalDurationMs = row.totalDurationMs,
                )
            }
        }

    /** Daily reading duration and pages for trend charts; buckets are aligned to [dayMillis]. */
    fun dailyReading(kind: String? = null, since: Long = 0L, dayMillis: Long = 86_400_000L): Flow<List<ReadingSessionDailyRow>> =
        dao.observeDailyReading(kind, since, dayMillis)

    /** Export path: all sessions for the encrypted backup. */
    suspend fun getAllRows(): List<ReadingSession> = dao.getAll().map { it.toDomain() }

    suspend fun replaceAllRows(rows: List<ReadingSession>) = dao.upsertAll(rows.map { it.toEntity() })

    suspend fun deleteAll() = dao.deleteAll()

    companion object {
        const val DEFAULT_TOP_BOOKS: Int = 10
    }
}
