package com.raven.app.core.common

import com.raven.app.core.model.AdvancedSearchFilters
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class BlockedTermExcludeInjectionTest {

    private fun testDictionary(): TagDictionary = TagDictionary(
        mapOf(
            "big-breasts" to "巨乳",
            "stockings" to "丝袜",
            "tentacles" to "触手",
        ),
    )

    @Test
    fun `feed filters gain localized blocked terms as server exclude slugs`() {
        val dict = testDictionary()
        val filters = AdvancedSearchFilters(excludeTags = listOf("guro"))

        val injected = BlockedTermExcludeInjection.apply(
            filters = filters,
            effectiveBlockedTerms = listOf("巨乳", "触手"),
            tagDictionary = dict,
        )

        assertEquals(listOf("guro", "big breasts", "tentacles"), injected.excludeTags)
        // Existing user filters are preserved for every other field.
        assertEquals(filters.includeTags, injected.includeTags)
        assertEquals(filters.publishedFrom, injected.publishedFrom)
    }

    @Test
    fun `no blocked terms returns the very same filter instance`() {
        val filters = AdvancedSearchFilters(excludeTags = listOf("guro"))
        assertSame(
            filters,
            BlockedTermExcludeInjection.apply(filters, emptyList(), testDictionary()),
        )
    }

    @Test
    fun `already-covered terms do not duplicate and the term budget is respected`() {
        val dict = testDictionary()
        val filters = AdvancedSearchFilters(excludeTags = listOf("Big-Breasts", " guro "))

        val injected = BlockedTermExcludeInjection.apply(
            filters = filters,
            effectiveBlockedTerms = listOf("巨乳", "巨乳", "丝袜"),
            tagDictionary = dict,
            maxTerms = 3,
        )

        assertEquals(listOf("Big-Breasts", "guro", "stockings"), injected.excludeTags)
        assertEquals(3, injected.excludeTags.size)
    }

    @Test
    fun `unknown terms contribute nothing by default and are preserved when retainUnmappedTerms is enabled`() {
        val dict = testDictionary()
        val filters = AdvancedSearchFilters(excludeTags = listOf("guro"))
        val defaultInjected = BlockedTermExcludeInjection.apply(
            filters = filters,
            effectiveBlockedTerms = listOf("不存在的标签"),
            tagDictionary = dict,
        )
        assertTrue(defaultInjected.excludeTags.contains("guro"))
        assertEquals(filters.excludeTags, defaultInjected.excludeTags)

        val retained = BlockedTermExcludeInjection.apply(
            filters = filters,
            effectiveBlockedTerms = listOf("不存在的标签", "巨乳"),
            tagDictionary = dict,
            retainUnmappedTerms = true,
        )
        assertEquals(listOf("guro", "不存在的标签", "big breasts"), retained.excludeTags)
    }

    @Test
    fun `round-robin budget prevents one multi-synonym term from starving later blocked terms`() {
        val dict = TagDictionary(
            mapOf(
                "ntr" to "牛头人",
                "netorare" to "牛头人",
                "cuckold" to "牛头人",
                "guro" to "猎奇",
                "snuff" to "猎奇",
                "scat" to "排泄",
            ),
        )
        val merged = BlockedTermExcludeInjection.merge(
            existingExcludeTags = emptyList(),
            effectiveBlockedTerms = listOf("牛头人", "猎奇", "排泄"),
            tagDictionary = dict,
            maxTerms = 4,
            maxSlugsPerTerm = 2,
        )
        // First pass picks one primary slug from each blocked term before taking secondary synonyms
        assertEquals(listOf("ntr", "guro", "scat", "netorare"), merged)
    }
}
