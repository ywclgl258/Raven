package com.raven.app.feature.reader

import com.raven.app.core.common.RustParsers
import com.raven.app.core.database.domain.LikeRecommendationEngine
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteId
import org.junit.Assert.assertEquals
import org.junit.Test

class GalleryCandidatesTest {
    @Test
    fun identicalQueriesAreFetchedOnceAndKeepEverySourceSlot() {
        val tags = listOf("Artist", "Series", "", "Artist")
        val raw = "[Group] Series 第3话"
        for (scopes in listOf(emptyList(), listOf(SearchScope.AUTHOR), listOf(SearchScope.TAG), SearchScope.entries)) {
            for (title in listOf(raw, "artist", "a".repeat(31) + "𠮷", "第九章", "")) {
                val actual = GalleryQueries.plan(" Artist ", title, tags, scopes)
                assertEquals(kotlinPlan(" Artist ", title, tags, scopes), actual)
            }
        }
        val merged = GalleryQueries.plan("Artist", raw, tags, emptyList())
        assertEquals(listOf("Artist", "Series"), merged.requests.map { it.text })
        assertEquals(listOf(0, 1, 0, 1, -1, 0), merged.slots)
        val scoped = GalleryQueries.plan("Artist", raw, tags, listOf(SearchScope.AUTHOR, SearchScope.TAG))
        assertEquals(listOf(0, 1, 2, 3, -1, 2), scoped.slots)
    }

    private fun item(id: String) = MediaItem(SiteId.WNACG, id, "", MediaKind.COMIC, id)

    @Test
    fun keepsFirstMetadataAndEverySourceWithoutRefillingRejectedSlots() {
        val shown = item("current")
        val original = item("same")
        val repeated = original.copy(title = "different")
        val authors = listOf(shown, item("alias"), repeated) + (1..10).map { item(it.toString()) }
        val batch = GalleryCandidates(
            shown.compositeKey, "alias", listOf(original), authors, listOf(repeated, shown),
            listOf("alpha" to listOf(repeated, repeated), "beta" to listOf(original), null to listOf(item("other"))),
        )
        val result = batch.merge()
        assertEquals(listOf(original) + authors.subList(3, 12) + item("other"), result.allCandidates)
        assertEquals(setOf(original.compositeKey), result.titleKeys)
        assertEquals(10, result.authorKeys.size)
        assertEquals(mapOf(original.compositeKey to setOf("alpha", "beta")), result.tagHints)
        assertEquals(
            kotlinMerge(shown.compositeKey, "alias", listOf(original), authors, listOf(repeated, shown),
                listOf("alpha" to listOf(repeated, repeated), "beta" to listOf(original), null to listOf(item("other")))),
            result,
        )
        if (RustParsers.available) assertEquals(result, batch.nativeMerge())
    }

    @Test
    fun emptySourcesDoNotGenerateRecommendations() {
        val empty = GalleryCandidates("site:1", "1", emptyList(), emptyList(), emptyList(), emptyList())
        assertEquals(emptyList<MediaItem>(), empty.merge().allCandidates)
        if (RustParsers.available) {
            assertEquals(kotlinMerge("site:1", "1", emptyList(), emptyList(), emptyList(), emptyList()), empty.nativeMerge())
        }
    }

    private fun kotlinPlan(
        author: String, title: String, tags: List<String>, scopes: List<SearchScope>,
    ): GalleryQueries {
        val name = author.trim()
        val core = LikeRecommendationEngine.extractCoreTitleQuery(title)
        val requests = linkedMapOf<GalleryQuery, Int>()
        fun slot(scope: SearchScope, query: String): Int {
            if (query.isEmpty()) return -1
            val target = if (scope in scopes) scope else SearchScope.ALL
            return requests.getOrPut(GalleryQuery(target, query)) { requests.size }
        }
        val slots = buildList {
            add(if (name.length >= 2) slot(SearchScope.AUTHOR, name) else -1)
            add(if (core.length >= 2 && !core.equals(name, ignoreCase = true)) slot(SearchScope.ALL, core) else -1)
            tags.forEach { add(slot(SearchScope.TAG, it)) }
        }
        return GalleryQueries(requests.keys.toList(), slots)
    }

    private fun kotlinMerge(
        current: String,
        expectedId: String,
        related: List<MediaItem>,
        author: List<MediaItem>,
        title: List<MediaItem>,
        tags: List<Pair<String?, List<MediaItem>>>,
    ): SimilarCandidateSnapshot {
        fun eligible(items: List<MediaItem>, limit: Int) =
            items.take(limit).filterNot { it.compositeKey == current || it.id == expectedId }
        val authors = eligible(author, AUTHOR_WINDOW)
        val titles = eligible(title, 10)
        val tagItems = tags.map { (key, items) -> key to eligible(items, 10) }
        val hints = linkedMapOf<String, MutableSet<String>>()
        tagItems.forEach { (key, items) ->
            if (key != null) items.forEach { hints.getOrPut(it.compositeKey, ::linkedSetOf).add(key) }
        }
        return SimilarCandidateSnapshot(
            (related + authors + titles + tagItems.flatMap { it.second }).distinctBy { it.compositeKey },
            authors.mapTo(linkedSetOf()) { it.compositeKey },
            titles.mapTo(linkedSetOf()) { it.compositeKey },
            hints,
        )
    }
}
