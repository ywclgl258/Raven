package com.raven.app.feature.reader.novel

import com.raven.app.core.common.RustParsers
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

    fun search(chapters: List<NovelChapterContent>, rawQuery: String): List<NovelSearchHit> =
        checkNotNull(RustParsers.request(732, {
            text("SEARCH")
            text(rawQuery)
            int(MAX_HITS)
            int(SNIPPET_RADIUS)
            int(chapters.size)
            chapters.forEach { chapter ->
                int(chapter.blocks.size)
                chapter.blocks.forEach { block ->
                    when (block) {
                        is NovelContentBlock.Paragraph -> {
                            flag(true)
                            text(block.text)
                        }
                        is NovelContentBlock.Image -> {
                            flag(false)
                            text("")
                        }
                    }
                }
            }
        }) {
            List(count(5 * Int.SIZE_BYTES).also { require(it <= MAX_HITS) }) {
                val chapterIndex = int().also { require(it in chapters.indices) }
                val blockIndex = int()
                val charStart = int()
                val charEnd = int()
                val snippetText = text()
                val chapter = chapters[chapterIndex]
                NovelSearchHit(
                    chapterId = chapter.chapterId,
                    chapterTitle = chapter.title,
                    chapterUrl = chapter.url,
                    blockIndex = blockIndex,
                    charStart = charStart,
                    charEnd = charEnd,
                    snippet = snippetText,
                )
            }
        }) { "Rust novel search (op 732) unavailable" }
}
