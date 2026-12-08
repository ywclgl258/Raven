package com.raven.app.core.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TagSlugNormalizerTest {

    @Test
    fun `namespace splitting strips exclusion prefix and keeps raw bare part`() {
        assertEquals("female" to "big_breasts", TagSlugNormalizer.splitNamespace("-female:big_breasts"))
        assertEquals("" to "plain-tag", TagSlugNormalizer.splitNamespace("  plain-tag "))
        assertEquals("time" to "date", TagSlugNormalizer.splitNamespace("time:date"))
    }

    @Test
    fun `bare slug normalization collapses separators whitespace and casing`() {
        assertEquals("black latex stockings", TagSlugNormalizer.normalizeBareSlug("--Black__Latex--Stockings  "))
        assertEquals("", TagSlugNormalizer.normalizeBareSlug(" - "))
    }

    @Test
    fun `chinese keys are simplified and optional namespaced keys normalized`() {
        assertEquals("触手", TagSlugNormalizer.normalizeChineseKey("  触手 "))
        assertEquals("female" to "big breasts", TagSlugNormalizer.parseNamespacedKey("Female:Big_Breasts"))
        assertTrue(TagSlugNormalizer.containsCjk("巨乳"))
        assertTrue(!TagSlugNormalizer.containsCjk("big breasts"))
    }

    @Test
    fun `singular and plural candidates cover common english inflections`() {
        assertEquals(listOf("stocking"), TagSlugNormalizer.singularCandidates("stockings"))
        assertEquals(listOf("big breast"), TagSlugNormalizer.singularCandidates("big breasts"))
        assertTrue(TagSlugNormalizer.singularCandidates("glass").isEmpty())

        assertEquals(listOf("stockings"), TagSlugNormalizer.pluralCandidates("stocking"))
        assertTrue(TagSlugNormalizer.pluralCandidates("stockings").isEmpty())
        assertTrue("foxes" in TagSlugNormalizer.pluralCandidates("fox"))
        assertTrue("lady" in TagSlugNormalizer.singularCandidates("ladies"))
    }
}
