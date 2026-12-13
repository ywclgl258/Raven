package com.raven.app.feature.reader.novel

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.NovelChapterContent
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.ReadingProgress
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Chapter progress + reading-history persistence. Kept out of [NovelReaderViewModel] so the
 * ViewModel stays under the 250-line budget; throttling and latest-position tracking live here.
 */
internal class NovelReaderProgressDelegate(
    private val scope: CoroutineScope,
    private val dispatchers: AppDispatchers,
    private val historyRepository: HistoryRepository,
    private val novelChapterCache: NovelChapterCache,
    private val siteId: SiteId,
    private val route: RavenRoute.NovelReader,
    private val isPrivate: () -> Boolean,
    private val state: () -> NovelReaderUiState,
    private val update: ((NovelReaderUiState) -> NovelReaderUiState) -> Unit,
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    private val writes = Mutex()
    private var lastPersistedAtMs: Long = 0L
    private var lastPersistedPercent: Int = -1
    private var latestPosition: NovelChapterProgress? = null

    fun report(blockIndex: Int, percent: Int) {
        val clampedPercent = percent.coerceIn(0, 100)
        val clampedBlock = blockIndex.coerceAtLeast(0)
        if (state().readingPercent != clampedPercent) {
            update { it.copy(readingPercent = clampedPercent) }
        }
        val content = state().content ?: return
        if (isPrivate()) {
            latestPosition = null
            return
        }
        val now = clockMs()
        latestPosition = NovelChapterProgress(clampedPercent, clampedBlock, now)
        if (kotlin.math.abs(clampedPercent - lastPersistedPercent) >= 2 || now - lastPersistedAtMs >= 1_500L) {
            lastPersistedPercent = clampedPercent
            lastPersistedAtMs = now
            persist(content, clampedPercent, clampedBlock)
        }
    }

    /** Persists the restored position right after a chapter load, bypassing the throttle. */
    fun persistInitial(content: NovelChapterContent, percent: Int, blockIndex: Int, privateAtStart: Boolean) {
        lastPersistedPercent = -1
        latestPosition = null
        if (privateAtStart || isPrivate()) return
        latestPosition = NovelChapterProgress(percent, blockIndex, clockMs())
        persist(content, percent, blockIndex)
    }

    fun flush() {
        val content = state().content ?: return
        val position = latestPosition ?: return
        persist(content, position.percent, position.blockIndex)
    }

    private fun persist(content: NovelChapterContent, percent: Int, blockIndex: Int) {
        if (isPrivate()) return
        scope.launch {
            writes.withLock {
                withContext(dispatchers.io) { writeProgress(content, percent, blockIndex) }
            }
        }
    }

    private suspend fun writeProgress(content: NovelChapterContent, percent: Int, blockIndex: Int) {
        if (isPrivate()) return
        novelChapterCache.saveChapterProgress(siteId, route.mediaId, content.chapterId, percent, blockIndex)
        val allChapters = state().volumes.flatMap { it.chapters }
        val index = allChapters.indexOfFirst { it.id == content.chapterId }.let { if (it >= 0) it + 1 else 1 }
        val total = allChapters.size.coerceAtLeast(index)
        historyRepository.saveReadingProgress(
            ReadingProgress(
                siteId = siteId, mediaId = "${route.mediaId}:${content.chapterId}", url = content.url,
                title = content.title, coverUrl = state().coverUrl, kind = MediaKind.NOVEL,
                currentPage = index, totalPages = total, updatedAt = clockMs(),
                seriesId = route.mediaId,
                seriesTitle = state().novelTitle.ifBlank { route.novelTitle },
                seriesUrl = route.novelUrl,
            ),
        )
        update { current ->
            val nextMap = current.chapterProgress.toMutableMap()
            nextMap[content.chapterId] = NovelChapterProgress(percent, blockIndex, clockMs())
            current.copy(chapterProgress = nextMap)
        }
    }
}
