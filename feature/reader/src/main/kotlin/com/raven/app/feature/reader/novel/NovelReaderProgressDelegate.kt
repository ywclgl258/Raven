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
    private val state: () -> NovelReaderUiState,
    private val update: ((NovelReaderUiState) -> NovelReaderUiState) -> Unit,
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    private var lastPersistedAtMs: Long = 0L
    private var lastPersistedPercent: Int = -1
    private var latestBlockIndex: Int = 0
    private var latestPercent: Int = 0

    fun report(blockIndex: Int, percent: Int) {
        val clampedPercent = percent.coerceIn(0, 100)
        val clampedBlock = blockIndex.coerceAtLeast(0)
        latestBlockIndex = clampedBlock
        latestPercent = clampedPercent
        if (state().readingPercent != clampedPercent) {
            update { it.copy(readingPercent = clampedPercent) }
        }
        val content = state().content ?: return
        val now = clockMs()
        if (kotlin.math.abs(clampedPercent - lastPersistedPercent) >= 2 || now - lastPersistedAtMs >= 1_500L) {
            lastPersistedPercent = clampedPercent
            lastPersistedAtMs = now
            persist(content, clampedPercent, clampedBlock)
        }
    }

    /** Persists the restored position right after a chapter load, bypassing the throttle. */
    fun persistInitial(content: NovelChapterContent, percent: Int, blockIndex: Int) {
        latestBlockIndex = blockIndex
        latestPercent = percent
        lastPersistedPercent = -1
        persist(content, percent, blockIndex)
    }

    fun flush() {
        val content = state().content ?: return
        persist(content, latestPercent, latestBlockIndex)
    }

    private fun persist(content: NovelChapterContent, percent: Int, blockIndex: Int) {
        scope.launch(dispatchers.io) {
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
}
