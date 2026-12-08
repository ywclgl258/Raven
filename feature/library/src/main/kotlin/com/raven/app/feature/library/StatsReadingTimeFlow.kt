package com.raven.app.feature.library

import com.raven.app.core.database.repository.ReadingSessionRepository
import com.raven.app.core.model.ReadingSessionKind
import com.raven.app.core.model.ReadingTimeStat
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf

/** Reading categories shown in the stats reading-time section. */
enum class ReadingTimeKind(val label: String) {
    COMIC("漫画"),
    NOVEL("小说"),
}

/** One ranked work plus its category, so mixed comic/novel rows can show a small kind tag. */
data class ReadingBookEntry(
    val stat: ReadingTimeStat,
    val kind: ReadingTimeKind,
)

/** Total reading time (comic + novel) + merged top works across both categories. */
internal data class ReadingTimeSnapshot(
    val totalDurationMs: Long = 0L,
    val topBooks: List<ReadingBookEntry> = emptyList(),
)

/**
 * Reads the comic and novel reading-time streams in one place so [StatsViewModel]'s combine stays
 * readable. Only [ReadingSessionKind.COMIC] and [ReadingSessionKind.NOVEL] are counted; merged top
 * works are sorted by accumulated time and truncated to [ReadingSessionRepository.DEFAULT_TOP_BOOKS].
 * The repository is optional (tests may omit it), in which case the snapshot is empty.
 */
internal fun readingTimeFlow(repository: ReadingSessionRepository?): Flow<ReadingTimeSnapshot> =
    repository?.let { repo ->
        combine(
            repo.totalDurationMs(ReadingSessionKind.COMIC),
            repo.totalDurationMs(ReadingSessionKind.NOVEL),
            repo.topBooks(ReadingSessionKind.COMIC),
            repo.topBooks(ReadingSessionKind.NOVEL),
        ) { comicTotal, novelTotal, comicTop, novelTop ->
            val merged = (comicTop.map { ReadingBookEntry(it, ReadingTimeKind.COMIC) } +
                novelTop.map { ReadingBookEntry(it, ReadingTimeKind.NOVEL) })
                .sortedByDescending { it.stat.totalDurationMs }
                .take(ReadingSessionRepository.DEFAULT_TOP_BOOKS)
            ReadingTimeSnapshot(totalDurationMs = comicTotal + novelTotal, topBooks = merged)
        }
    } ?: flowOf(ReadingTimeSnapshot())
