package com.raven.app.feature.reader.novel

import com.raven.app.core.model.NovelChapterContent
import com.raven.app.core.model.NovelContentBlock

/** One match inside the loaded or cached chapters of the current novel. */
data class NovelSearchHit(
    val chapterId: String,
    val chapterTitle: String,
    val chapterUrl: String,
    val blockIndex: Int,
    val charStart: Int,
    val charEnd: Int,
    val snippet: String,
)

data class NovelSearchState(
    val isOpen: Boolean = false,
    val query: String = "",
    val isSearching: Boolean = false,
    val hits: List<NovelSearchHit> = emptyList(),
    val activeHit: NovelSearchHit? = null,
)

/** Pure full-text scan of paragraph blocks; offsets are relative to each paragraph. */
object NovelSearchEngine {
    private const val SNIPPET_RADIUS = 24
    private const val MAX_HITS = 200

    fun search(chapters: List<NovelChapterContent>, rawQuery: String): List<NovelSearchHit> {
        val query = rawQuery.trim()
        if (query.length < 2) return emptyList()
        val hits = mutableListOf<NovelSearchHit>()
        for (chapter in chapters) {
            chapter.blocks.forEachIndexed { index, block ->
                if (hits.size >= MAX_HITS) return@forEachIndexed
                if (block !is NovelContentBlock.Paragraph) return@forEachIndexed
                var from = 0
                while (hits.size < MAX_HITS) {
                    val at = block.text.indexOf(query, from, ignoreCase = true)
                    if (at < 0) break
                    hits += NovelSearchHit(
                        chapterId = chapter.chapterId,
                        chapterTitle = chapter.title,
                        chapterUrl = chapter.url,
                        blockIndex = index,
                        charStart = at,
                        charEnd = at + query.length,
                        snippet = snippet(block.text, at, at + query.length),
                    )
                    from = at + query.length
                }
            }
        }
        return hits
    }

    private fun snippet(text: String, start: Int, end: Int): String {
        val from = (start - SNIPPET_RADIUS).coerceAtLeast(0)
        val to = (end + SNIPPET_RADIUS).coerceAtMost(text.length)
        val prefix = if (from > 0) "…" else ""
        val suffix = if (to < text.length) "…" else ""
        return prefix + text.substring(from, to) + suffix
    }
}
