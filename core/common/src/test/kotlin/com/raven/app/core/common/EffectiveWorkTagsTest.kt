package com.raven.app.core.common

import com.raven.app.core.model.TagRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EffectiveWorkTagsTest {
    @Test
    fun classifiesAuthorAndArtistNamespacesCaseInsensitively() {
        assertTrue(EffectiveWorkTags.isAuthorTag(TagRef("alice", "Alice", namespace = " Author ")))
        assertTrue(EffectiveWorkTags.isAuthorTag(TagRef("bob", "Bob", namespace = "ARTIST")))
        assertFalse(EffectiveWorkTags.isAuthorTag(TagRef("sci-fi", "Sci-Fi", namespace = "genre")))
    }

    @Test
    fun overrideReplacesSiteAuthorsAndNormalizesLabelsAndNamespaces() {
        val siteAuthors = listOf(TagRef("orig", "", namespace = "artist"))
        val fallback = EffectiveWorkTags.effectiveAuthorTags(siteAuthors, override = emptyList())
        assertEquals(listOf(TagRef("orig", "orig", namespace = "author")), fallback)

        val override = listOf(TagRef("custom", "Custom", namespace = "artist"))
        assertEquals(
            listOf(TagRef("custom", "Custom", namespace = "author")),
            EffectiveWorkTags.effectiveAuthorTags(siteAuthors, override),
        )
    }

    @Test
    fun tagGroupAndSearchableTagsExcludeOriginalAuthorsAndAppendEffectiveOnes() {
        val cached = listOf(
            TagRef("orig", "Orig", namespace = "author"),
            TagRef("mecha", "Mecha", namespace = "theme"),
        )
        val effective = listOf(TagRef("new", "New", namespace = "author"))
        assertEquals(listOf(TagRef("mecha", "Mecha", namespace = "theme")), EffectiveWorkTags.tagGroupTags(cached))
        assertEquals(
            listOf(TagRef("mecha", "Mecha", namespace = "theme"), TagRef("new", "New", namespace = "author")),
            EffectiveWorkTags.searchableTags(cached, effective),
        )
    }
}
