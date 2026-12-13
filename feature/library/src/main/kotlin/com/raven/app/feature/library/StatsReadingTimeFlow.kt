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

internal data class ReadingTimeSnapshot(val entries: List<ReadingBookEntry> = emptyList()) {
    val totalDurationMs: Long get() = entries.sumOf { it.stat.totalDurationMs }
    val topBooks: List<ReadingBookEntry> get() = entries.take(ReadingSessionRepository.DEFAULT_TOP_BOOKS)

    fun visibleTo(allows: (ReadingTimeStat) -> Boolean) = ReadingTimeSnapshot(entries.filter { allows(it.stat) })
}

// Rank after applying the library visibility rules, including when the first ten rows are private.
internal fun readingTimeFlow(repository: ReadingSessionRepository?, since: Long = 0L): Flow<ReadingTimeSnapshot> =
    repository?.let { repo ->
        combine(
            repo.topBooks(ReadingSessionKind.COMIC, Int.MAX_VALUE, since),
            repo.topBooks(ReadingSessionKind.NOVEL, Int.MAX_VALUE, since),
        ) { comics, novels ->
            val books = comics.map { ReadingBookEntry(it, ReadingTimeKind.COMIC) } +
                novels.map { ReadingBookEntry(it, ReadingTimeKind.NOVEL) }
            ReadingTimeSnapshot(books.sortedByDescending { it.stat.totalDurationMs })
        }
    } ?: flowOf(ReadingTimeSnapshot())
