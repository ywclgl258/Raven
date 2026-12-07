package com.raven.app.feature.reader.novel

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.model.NovelChapterContent
import com.raven.app.core.model.NovelContentBlock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * In-book search over cached + current chapters and plain-text export assembly.
 * Kept separate from the ViewModel to respect the 250-line file budget.
 */
internal class NovelSearchDelegate(
    private val scope: CoroutineScope,
    private val dispatchers: AppDispatchers,
    private val novelChapterCache: NovelChapterCache,
    private val siteId: com.raven.app.core.model.SiteId,
    private val mediaId: String,
    private val state: () -> NovelReaderUiState,
    private val update: ((NovelReaderUiState) -> NovelReaderUiState) -> Unit,
    private val loadChapter: (String, String?) -> Unit,
) {
    fun open() = update { it.copy(search = it.search.copy(isOpen = true)) }

    fun close() = update { it.copy(search = it.search.copy(isOpen = false, activeHit = null)) }

    fun setQuery(query: String) {
        update { it.copy(search = it.search.copy(query = query)) }
        if (query.trim().length < 2) {
            update { it.copy(search = it.search.copy(hits = emptyList(), isSearching = false, activeHit = null)) }
            return
        }
        scope.launch {
            update { it.copy(search = it.search.copy(isSearching = true)) }
            val chapters = withContext(dispatchers.io) { loadSearchableChapters() }
            val hits = NovelSearchEngine.search(chapters, query)
            update { it.copy(search = it.search.copy(isSearching = false, hits = hits)) }
        }
    }

    fun jumpTo(hit: NovelSearchHit) {
        update { it.copy(search = it.search.copy(isOpen = false, activeHit = hit), highlightBlockIndex = hit.blockIndex) }
        val current = state().content
        if (current?.chapterId != hit.chapterId) {
            loadChapter(hit.chapterUrl, hit.chapterId)
        } else {
            update { it.copy(initialBlockIndex = hit.blockIndex) }
        }
    }

    /** Assembles plain text for every cached chapter plus the current one. */
    suspend fun buildTxtExport(title: String): String? = withContext(dispatchers.io) {
        val chapters = loadSearchableChapters()
        if (chapters.isEmpty()) return@withContext null
        buildString {
            appendLine(title)
            appendLine()
            for (chapter in chapters) {
                appendLine(chapter.title)
                appendLine()
                chapter.blocks.forEach { block ->
                    if (block is NovelContentBlock.Paragraph) {
                        appendLine(block.text)
                        appendLine()
                    }
                }
                appendLine()
            }
        }
    }

    private suspend fun loadSearchableChapters(): List<NovelChapterContent> {
        val current = state().content
        val cached = novelChapterCache
            .cachedChapterIds(siteId, mediaId)
            .mapNotNull { novelChapterCache.readChapter(siteId, mediaId, it) }
        return (if (current != null) listOf(current) + cached else cached).distinctBy { it.chapterId }
    }
}
