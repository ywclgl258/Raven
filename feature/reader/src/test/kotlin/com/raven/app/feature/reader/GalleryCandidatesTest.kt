package com.raven.app.feature.reader

import com.raven.app.core.common.RustParsers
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
                assertEquals(GalleryQueries.kotlinPlan(" Artist ", title, tags, scopes), actual)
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
        assertEquals(batch.kotlinMerge(), result)
        if (RustParsers.available) assertEquals(result, batch.nativeMerge())
    }

    @Test
    fun emptySourcesDoNotGenerateRecommendations() {
        val empty = GalleryCandidates("site:1", "1", emptyList(), emptyList(), emptyList(), emptyList())
        assertEquals(emptyList<MediaItem>(), empty.merge().allCandidates)
        if (RustParsers.available) assertEquals(empty.kotlinMerge(), empty.nativeMerge())
    }
}
