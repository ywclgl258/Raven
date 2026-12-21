package com.raven.app.core.common

import com.raven.app.core.model.TagTranslationSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TagDictionaryTest {

    @Test
    fun dynamicLayersPreserveReverseOrderAndCreatorIsolationAcrossBatches() {
        val scoped = buildMap {
            put("Artist:creator-name", "别名")
            put("Category:First_entry", "別名")
            repeat(2_100) { put("Category:tag-$it", "第$it") }
            put("Category:Last_entry", "別名")
            put("Other:first-entry", "別名")
        }
        val layer = buildCommunityLayer(mapOf("explicit" to "別名"), scoped)
        assertEquals(null, layer.bare["creator name"])
        assertEquals("别名", layer.namespaced["artist:creator name"])
        val reverseKey = TagSlugNormalizer.normalizeChineseKey("別名")
        assertEquals(listOf("explicit", "first entry", "last entry"), layer.reverseZhToEn[reverseKey])
        assertEquals(2_105, layer.count)
        val custom = buildCustomLayer(emptyMap(), mapOf("Category:First_entry" to "覆盖"))
        assertEquals(null, custom.bare["first entry"])
        assertEquals("覆盖", custom.namespaced["category:first entry"])
    }

    private fun testDictionary(): TagDictionary = TagDictionary(
        mapOf(
            "big-breasts" to "巨乳",
            "stockings" to "丝袜",
            "tentacles" to "触手",
            "glasses" to "眼镜",
            "blonde" to "金发",
            "elf" to "精灵",
            "maid" to "女仆",
            "futanari" to "扶她",
            "futa" to "扶她",
        ),
    )

    @Test
    fun `four-tier tag dictionary enforces custom over community over builtin and normalizes inflections`() {
        val dict = testDictionary()
        dict.updateDynamicLayers(
            communityBare = mapOf(
                "black" to "黑色",
                "latex" to "乳胶",
                "girl" to "少女",
                "stockings" to "长筒袜",
                "fox" to "狐狸",
            ),
            communityNamespaced = mapOf(
                "female:stockings" to "女式长袜",
                "character:rem" to "蕾姆",
            ),
            customBare = mapOf(
                "elf" to "高阶精灵",
            ),
            customNamespaced = mapOf(
                "female:stockings" to "自定义丝袜",
            ),
        )

        // Tier 1: User Custom namespaced > bare
        assertEquals("自定义丝袜", dict.translate("female:stockings"))
        assertEquals("自定义丝袜", dict.translate("stockings", namespace = "female"))
        assertEquals("高阶精灵", dict.translate("ELF"))
        // Tier 2: Community bare & namespaced beat built-in
        assertEquals("长筒袜", dict.translate("stockings"))
        assertEquals("长筒袜", dict.translate("stocking")) // plural fallback -> stockings
        assertEquals("蕾姆", dict.translate("character:rem"))
        assertEquals("狐狸", dict.translate("foxes")) // -es singularization
        // Tier 3: Built-in with separator & plural/singular normalization
        assertEquals("巨乳", dict.translate("female:big_breasts"))
        assertEquals("巨乳", dict.translate("big-breast")) // plural fallback -> big breasts
        assertEquals("眼镜", dict.translate("glasses"))
        // Tier 4: Compound-word smart splitter
        assertEquals("黑色 乳胶 长筒袜", dict.translate("black_latex_stockings"))
        assertEquals("金发 高阶精灵 少女", dict.translate("blonde-elf-girl"))
        assertEquals("巨乳 女仆", dict.translate("big breasts maid"))
        // Avoids ugly partial gibberish when <2 segments match or <50% tokens translate
        assertNull(dict.translate("blonde unknownword"))
        assertNull(dict.translate("blonde elf foo bar baz"))
        assertNull(dict.translate("totally unknown tag"))

        // Reset restores built-in only
        dict.resetDynamicLayers()
        assertEquals(9, dict.size)
        assertEquals("丝袜", dict.translate("female:stockings"))
        assertEquals("精灵", dict.translate("elf"))
    }

    @Test
    fun `expandSynonyms, canonicalEnglishSlugs, and cross-layer suggestions work accurately`() {
        val dict = testDictionary()
        dict.updateDynamicLayers(
            communityBare = mapOf("sole female" to "单女主", "netorare" to "牛头人"),
            customBare = mapOf("custom_tag" to "自定义标签"),
        )

        val zhExpanded = dict.expandSynonyms("触手")
        assertTrue("触手" in zhExpanded)
        assertTrue("tentacles" in zhExpanded)

        val enExpanded = dict.expandSynonyms("tentacles")
        assertEquals(setOf("tentacles", "触手"), enExpanded)

        val nsExpanded = dict.expandSynonyms("female:stockings")
        assertEquals(setOf("female:stockings", "stockings", "丝袜"), nsExpanded)

        assertEquals(listOf("tentacles"), dict.canonicalEnglishSlugs("触手"))
        assertEquals(listOf("futanari", "futa"), dict.canonicalEnglishSlugs("扶她"))
        assertEquals(listOf("netorare"), dict.canonicalEnglishSlugs("牛头人"))
        assertEquals(listOf("big breasts"), dict.canonicalEnglishSlugs("big_breasts"))
        assertTrue(dict.canonicalEnglishSlugs("不存在的中文词").isEmpty())

        val enSuggest = dict.suggestions("custom", limit = 12)
        assertTrue(enSuggest.any { it.slug == "custom tag" && it.localizedName == "自定义标签" && it.source == TagTranslationSource.USER_CUSTOM })

        val zhSuggest = dict.suggestions("牛头", limit = 12)
        assertTrue(zhSuggest.any { it.slug == "netorare" && it.localizedName == "牛头人" && it.source == TagTranslationSource.COMMUNITY_EHTAG })

        // Independent custom & community layer updates preserve each other
        dict.updateCustomLayer(customBare = mapOf("solo custom" to "独立自定义"))
        assertEquals("独立自定义", dict.translate("solo_custom"))
        assertEquals("牛头人", dict.translate("netorare"))
        assertNull(dict.translate("custom_tag"))
    }

    @Test
    fun `community creator namespaces stay out of bare fallback while generic namespaces still translate`() {
        val dict = testDictionary()
        dict.updateDynamicLayers(
            communityNamespaced = mapOf(
                "group:1" to "1",
                "artist:2" to "2",
                "circle:3" to "3",
                "studio:4" to "4",
                "female:big breasts" to "巨乳改",
                "tag:sole female" to "单女主",
            ),
        )

        assertEquals("1", dict.translate("group:1"))
        assertNull(dict.translate("1", namespace = "category"))
        assertNull(dict.translate("2"))
        assertNull(dict.translate("3"))
        assertNull(dict.translate("4"))
        assertEquals("巨乳改", dict.translate("big breasts", namespace = "tag"))
        assertEquals("单女主", dict.translate("sole female", namespace = "tag"))
        assertEquals(setOf("big breasts", "巨乳改"), dict.expandSynonyms("巨乳改"))
    }
}
