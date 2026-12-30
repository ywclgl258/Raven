package com.raven.app.feature.reader

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SearchScope

internal const val AUTHOR_WINDOW = 12

internal data class GalleryQuery(val scope: SearchScope, val text: String)

internal data class GalleryQueries(
    val requests: List<GalleryQuery>,
    val slots: List<Int>,
) {
    companion object {
        fun plan(
            author: String, title: String, tags: List<String>, scopes: List<SearchScope>,
        ): GalleryQueries {
            if (author.isBlank() && title.isBlank() && tags.all { it.isEmpty() }) {
                return GalleryQueries(emptyList(), List(tags.size + 2) { -1 })
            }
            return checkNotNull(RustParsers.request(95, {
                text(author)
                text(title)
                flag(SearchScope.AUTHOR in scopes)
                flag(SearchScope.TAG in scopes)
                strings(tags)
            }) {
                val calls = List(count(8).also { require(it <= tags.size + 2) }) {
                    val scope = when (int()) {
                        0 -> SearchScope.ALL
                        1 -> SearchScope.AUTHOR
                        2 -> SearchScope.TAG
                        else -> throw IllegalArgumentException("Unknown discovery scope")
                    }
                    require(scope == SearchScope.ALL || scope in scopes)
                    GalleryQuery(scope, text().also { require(it.isNotEmpty()) })
                }
                val slots = List(2 + tags.size) { int().also { require(it in -1 until calls.size) } }
                require(slots.filter { it >= 0 }.distinct() == calls.indices.toList())
                GalleryQueries(calls, slots)
            }) { "Rust gallery query planning (op 95) unavailable" }
        }
    }
}

internal data class SimilarCandidateSnapshot(
    val allCandidates: List<MediaItem>,
    val authorKeys: Set<String>,
    val titleKeys: Set<String>,
    val tagHints: Map<String, Set<String>>,
)

/** Query results stay in the host. Rust selects the original rows and the evidence for ranking each one. */
internal class GalleryCandidates(
    private val current: String,
    private val expectedId: String,
    private val related: List<MediaItem>,
    private val author: List<MediaItem>,
    private val title: List<MediaItem>,
    private val tags: List<Pair<String?, List<MediaItem>>>,
) {
    fun merge(): SimilarCandidateSnapshot = nativeMerge()

    internal fun nativeMerge(): SimilarCandidateSnapshot {
        val groups = listOf(related, author, title) + tags.map { it.second }
        val rows = groups.flatten()
        if (rows.isEmpty()) return SimilarCandidateSnapshot(emptyList(), emptySet(), emptySet(), emptyMap())
        return checkNotNull(RustParsers.request(94, {
            text(current)
            text(expectedId)
            int(groups.size)
            groups.forEach { group ->
                int(group.size)
                group.forEach { item -> text(item.compositeKey); text(item.id) }
            }
        }) {
            fun selected() = indices(rows.size).map(rows::get)
            val all = selected()
            val authors = selected().mapTo(linkedSetOf()) { it.compositeKey }
            val titles = selected().mapTo(linkedSetOf()) { it.compositeKey }
            val hints = linkedMapOf<String, MutableSet<String>>()
            tags.forEach { (key, _) ->
                val matches = selected()
                if (key != null) matches.forEach { hints.getOrPut(it.compositeKey, ::linkedSetOf).add(key) }
            }
            SimilarCandidateSnapshot(all, authors, titles, hints)
        }) { "Rust gallery candidate merge (op 94) unavailable" }
    }
}
