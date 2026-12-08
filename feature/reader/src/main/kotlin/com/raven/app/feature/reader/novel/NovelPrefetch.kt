package com.raven.app.feature.reader.novel

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.NovelChapterContent
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Prefetches the next chapter into the cache without changing the visible chapter. */
internal class NovelPrefetch(
    private val scope: CoroutineScope,
    private val dispatchers: AppDispatchers,
    private val siteRegistry: SiteRegistry,
    private val siteId: SiteId,
    private val cache: NovelChapterCache,
    private val sourceProvider: () -> com.raven.app.core.sitespi.NovelSource? = {
        siteRegistry.get(siteId)?.novelSource
    },
    private val state: () -> NovelReaderUiState,
    private val update: ((NovelReaderUiState) -> NovelReaderUiState) -> Unit,
) {
    private var job: Job? = null

    fun prefetchNext(current: NovelChapterContent) {
        val chapters = state().volumes.flatMap { it.chapters }
        val index = chapters.indexOfFirst { it.id == current.chapterId || it.url == current.url }
        val nextRef = chapters.getOrNull(index + 1)
        val nextUrl = nextRef?.url ?: current.nextChapterUrl ?: return
        val nextId = nextRef?.id ?: resolveNovelChapterIdFromUrl(nextUrl)
        if (nextId != null && nextId in state().cachedChapterIds) return
        job?.cancel()
        job = scope.launch(dispatchers.io) {
            runCatching {
                val source = sourceProvider() ?: return@launch
                val loaded = source.loadChapterContent(nextUrl)
                cache.writeChapter(loaded)
                update { it.copy(cachedChapterIds = it.cachedChapterIds + loaded.chapterId) }
            }.onFailure { err -> RavenLog.d("NovelReaderVM", "Next chapter prefetch skipped: ${err.message}") }
        }
    }
}
