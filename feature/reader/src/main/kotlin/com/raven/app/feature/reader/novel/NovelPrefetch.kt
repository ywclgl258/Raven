package com.raven.app.feature.reader.novel

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.NovelChapterContent
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.suspendRunCatching
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/** Prefetches the next chapter into the cache without changing the visible chapter. */
internal class NovelPrefetch(
    private val scope: CoroutineScope,
    private val dispatchers: AppDispatchers,
    private val siteRegistry: SiteRegistry,
    private val siteId: SiteId,
    private val cache: NovelChapterCache,
    private val isPrivate: () -> Boolean,
    private val sourceProvider: () -> com.raven.app.core.sitespi.NovelSource? = {
        siteRegistry.get(siteId)?.novelSource
    },
    private val state: () -> NovelReaderUiState,
    private val update: ((NovelReaderUiState) -> NovelReaderUiState) -> Unit,
) {
    private var job: Job? = null

    fun cancel() = job?.cancel()

    fun prefetchNext(current: NovelChapterContent) {
        if (isPrivate()) return
        val chapters = state().volumes.flatMap { it.chapters }
        val index = chapters.indexOfFirst { it.id == current.chapterId || it.url == current.url }
        val nextRef = if (index >= 0) chapters.getOrNull(index + 1) else null
        val nextUrl = nextRef?.url ?: current.nextChapterUrl ?: return
        val nextId = nextRef?.id ?: resolveNovelChapterIdFromUrl(nextUrl)
        if (nextId != null && nextId in state().cachedChapterIds) return
        job?.cancel()
        job = scope.launch(dispatchers.io) {
            suspendRunCatching {
                val source = sourceProvider() ?: return@launch
                val loaded = source.loadChapterContent(nextUrl)
                ensureActive()
                if (isPrivate()) return@launch
                cache.writeChapter(loaded)
                update { it.copy(cachedChapterIds = it.cachedChapterIds + loaded.chapterId) }
            }.onFailure { err -> RavenLog.d("NovelReaderVM", "Next chapter prefetch skipped: ${err.message}") }
        }
    }
}
