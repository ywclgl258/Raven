package com.raven.app.core.common

import com.raven.app.core.model.TagTranslationSource
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Covers the resident Rust community index (ops 76..=79): the JVM community layer is
 * released and every community lookup answers from the native core.
 */
class TagDictionaryNativeTest {
    @Test
    fun compareCommunityHeapWhenRequested() {
        if (System.getenv("RAVEN_TAG_HEAP") != "1") return
        check(RustParsers.available)
        val dictionary = TagDictionary(emptyMap())
        val count = 40_000
        fun heapBytes(): Long = List(3) {
            System.gc()
            Runtime.getRuntime().let { it.totalMemory() - it.freeMemory() }
        }.min()

        fun installJvm() {
            dictionary.updateCommunityLayer((0 until count).associate { "tag_$it" to "标签$it" })
        }

        fun installNative() {
            val entries = List(count) { Triple("", "tag_$it", "标签$it") }
            dictionary.markCommunityLayerNative(checkNotNull(NativeTagDictionary.load(entries)))
        }

        repeat(3) { round ->
            installJvm()
            assertEquals(count, dictionary.size)
            assertEquals("标签234", dictionary.translate("tag_234"))
            val before = heapBytes()
            installNative()
            assertEquals(count, dictionary.size)
            assertEquals("标签234", dictionary.translate("tag_234"))
            val after = heapBytes()
            println("RAVEN_TAG_HEAP round=$round rows=$count jvm=$before resident=$after delta=${before - after}")
        }
    }


    @After
    fun tearDown() {
        NativeTagDictionary.clear()
    }

    private fun residentDictionary(): TagDictionary {
        val resident = NativeTagDictionary.load(
            listOf(
                Triple("", "big_breasts", "巨乳"),
                Triple("female", "stockings", "女式长袜"),
                Triple("", "fox", "狐狸"),
                Triple("", "fox_girl", "狐狸女孩"),
                Triple("", "red_fox_tail", "红狐狸尾巴"),
            ),
        )
        checkNotNull(resident) { "resident index unavailable" }
        val dict = TagDictionary(mapOf("elf" to "精灵"))
        dict.markCommunityLayerNative(resident)
        return dict
    }

    @Test
    fun residentCommunityLayerAnswersTranslationsAndSize() {
        if (!RustParsers.available) return
        val dict = residentDictionary()

        // The JVM copy is released; the resident index holds the rows.
        assertEquals(0, dict.communityLayer.count)
        assertEquals(6, dict.size)

        assertEquals("巨乳", dict.translate("big-breasts"))
        assertEquals("巨乳", dict.translate("-big_breasts"))
        assertEquals("巨乳", dict.translate("female:big_breasts"))
        assertEquals("女式长袜", dict.translate("female:stockings"))
        assertEquals("女式长袜", dict.translate("stockings"))
        assertEquals("狐狸女孩", dict.translate("FOX GIRL"))
        assertNull(dict.translate("unknown tag"))
        // The built-in tier still answers when the resident index has no row.
        assertEquals("精灵", dict.translate("elf"))
    }

    @Test
    fun userCustomOverridesTheResidentCommunityLayer() {
        if (!RustParsers.available) return
        val dict = residentDictionary()
        dict.updateCustomLayer(customBare = mapOf("fox" to "自定义狐狸"))

        assertEquals("自定义狐狸", dict.translate("fox"))
        assertEquals("女式长袜", dict.translate("stockings"))
        assertEquals(7, dict.size)
    }

    @Test
    fun residentSuggestionsRankExactBeforePrefixAndContainment() {
        if (!RustParsers.available) return
        val dict = residentDictionary()

        val suggestions = dict.suggest("fox", limit = 5)
        val community = suggestions.filter { it.source == TagTranslationSource.COMMUNITY_EHTAG }
        assertEquals(listOf("fox", "fox girl", "red fox tail"), community.map { it.slug })
        assertEquals("狐狸", community.first().localizedName)

        // The Chinese name is matched by prefix as well.
        val zh = dict.suggest("狐狸女", limit = 5)
        assertTrue(zh.any { it.slug == "fox girl" && it.localizedName == "狐狸女孩" })
    }

    @Test
    fun residentReverseLookupMapsChineseBackToEnglish() {
        if (!RustParsers.available) return
        val dict = residentDictionary()

        assertEquals(listOf("fox"), dict.canonicalEnglishSlugs("狐狸"))
        assertTrue(dict.canonicalEnglishSlugs("不存在的中文词").isEmpty())
        assertTrue("狐狸" in dict.expandSynonyms("fox"))
    }
}
