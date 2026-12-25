package com.raven.app.core.common

import com.raven.app.core.model.TagTranslationSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TagDictionarySnapshotTest {
    @Test
    fun allEntriesAndLayerUpdatesReflectDynamicOverrides() {
        val dict = TagDictionary(mapOf("cat" to "猫", "dog" to "狗"))
        assertEquals(mapOf("cat" to "猫", "dog" to "狗"), dict.allEntries())
        assertEquals(2, dict.builtInSize)

        dict.updateCommunityLayer(
            communityBare = mapOf("fox" to "狐狸", "wolf" to "狼"),
            communityNamespaced = mapOf("character:alice" to "爱丽丝"),
        )
        dict.updateCustomLayer(
            customBare = mapOf("cat" to "猫咪"),
            customNamespaced = mapOf("artist:bob" to "鲍勃"),
        )
        val merged = dict.allEntries()
        assertEquals("猫咪", merged["cat"])
        assertEquals("狐狸", merged["fox"])
        assertTrue(dict.size > dict.builtInSize)

        val suggestions = dict.suggest("狐", limit = 5)
        assertTrue(suggestions.any { it.slug == "fox" && it.source == TagTranslationSource.COMMUNITY_EHTAG })

        val containsScan = dict.suggest("狸", limit = 5)
        assertTrue(containsScan.any { it.slug == "fox" })

        val page = dict.builtInSuggestionPage(1)
        assertEquals(1, page.size)
        assertEquals(TagTranslationSource.BUILTIN, page.single().source)

        assertEquals(0, sourceRankOf(TagTranslationSource.USER_CUSTOM))
        assertEquals(1, sourceRankOf(TagTranslationSource.BUILTIN))
        assertEquals(2, sourceRankOf(TagTranslationSource.COMMUNITY_EHTAG))
    }

    @Test
    fun blankQueryAndCompanionHelpersDelegateCleanly() {
        val dict = TagDictionary(mapOf("sci-fi" to "科幻", "mecha" to "机甲"))
        assertTrue(dict.suggest("", limit = 10).isEmpty())
        assertTrue(dict.suggest("me", limit = 0).isEmpty())
        assertEquals(2, dict.builtInTagEntries(10).size)
        assertEquals(1, dict.suggestions("me", 5).size)
        assertEquals("female", TagDictionary.normalizeNamespace(" Female "))
        assertEquals("female" to "stockings", TagDictionary.splitNamespace("female:stockings"))
        assertEquals("big breasts", TagDictionary.normalizeBareSlug("big_breasts"))
        assertNotNull(TagDictionary.loadFromClasspath(TagDictionary::class.java.classLoader))
    }
}
