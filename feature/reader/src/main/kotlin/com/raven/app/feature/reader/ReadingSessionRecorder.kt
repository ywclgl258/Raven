package com.raven.app.feature.reader

import com.raven.app.core.database.repository.ReadingSessionRepository
import com.raven.app.core.model.ReadingSession
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** 45s sits inside the 30–60s batch target while keeping row counts low. */
internal const val COMIC_SESSION_FLUSH_INTERVAL_MS: Long = 45_000L

internal const val NOVEL_SESSION_FLUSH_INTERVAL_MS: Long = 60_000L

/**
 * Accumulates foreground reading time for one reader session and flushes it to
 * [ReadingSessionRepository] in batches. The incognito guard lives in the repository, so
 * incognito sites record nothing while the timer still runs.
 *
 * - Flushes every [flushIntervalMs] while the reader stays resumed.
 * - [stop] flushes the remaining interval (called on dispose / app background).
 * - [onPageRead] accumulates the page counter for the next batch.
 */
internal class ReadingSessionRecorder(
    private val scope: CoroutineScope,
    private val repository: ReadingSessionRepository?,
    private val siteId: SiteId,
    private val mediaKind: String,
    private val mediaId: () -> String,
    private val mediaTitle: () -> String,
    private val flushIntervalMs: Long,
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    private var startedAtMs: Long = 0L
    private var lastTickMs: Long = 0L
    private var pagesRead: Int = 0
    private var ticker: Job? = null

    val isRunning: Boolean get() = ticker?.isActive == true

    fun start() {
        if (isRunning) return
        startedAtMs = clockMs()
        lastTickMs = startedAtMs
        ticker = scope.launch {
            while (isActive) {
                delay(flushIntervalMs)
                flush()
            }
        }
    }

    /** Call on each settled page turn; accumulates into the pending batch. */
    fun onPageRead() {
        pagesRead += 1
    }

    fun stop() {
        ticker?.cancel()
        ticker = null
        val repo = repository ?: return
        val duration = clockMs() - lastTickMs
        if (duration <= 0L) return
        val pages = pagesRead
        pagesRead = 0
        scope.launch { record(repo, duration, pages) }
    }

    private suspend fun flush() {
        val repo = repository ?: return
        val now = clockMs()
        val duration = now - lastTickMs
        if (duration <= 0L) return
        lastTickMs = now
        val pages = pagesRead
        pagesRead = 0
        record(repo, duration, pages)
        // Next interval starts at the flush boundary so long sessions never collapse into one row.
        startedAtMs = now
    }

    private suspend fun record(repo: ReadingSessionRepository, durationMs: Long, pages: Int) {
        val id = mediaId().ifBlank { return }
        // Passive recording: `bypassIncognito` stays false so the repository drops private sites.
        repo.record(
            siteId = siteId,
            mediaId = id,
            mediaTitle = mediaTitle().take(ReadingSession.MAX_TITLE_LENGTH),
            mediaKind = mediaKind,
            startedAt = startedAtMs,
            durationMs = durationMs,
            pagesRead = pages,
        )
    }
}
