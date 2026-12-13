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
    private var lastTickMs = 0L
    private var pagesRead = 0
    private var ticker: Job? = null

    val isRunning: Boolean get() = ticker?.isActive == true

    fun start() {
        if (isRunning || repository == null) return
        lastTickMs = clockMs()
        pagesRead = 0
        ticker = scope.launch {
            while (isActive) {
                delay(flushIntervalMs)
                flush()
            }
        }
    }

    fun onPageRead() {
        if (isRunning) pagesRead++
    }

    fun stop() {
        val job = ticker ?: return
        ticker = null
        job.cancel()
        flush()
    }

    private fun flush() {
        val repo = repository ?: return
        val start = lastTickMs
        lastTickMs = clockMs()
        val duration = lastTickMs - start
        val pages = pagesRead
        pagesRead = 0
        val id = mediaId()
        if (duration <= 0L || id.isBlank()) return
        val title = mediaTitle().take(ReadingSession.MAX_TITLE_LENGTH)
        scope.launch {
            repo.record(siteId, id, title, mediaKind, start, duration, pages)
        }
    }
}
