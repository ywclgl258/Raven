package com.raven.app.feature.library

import com.raven.app.core.common.TagDictionary
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SmartShelf
import com.raven.app.core.model.SmartShelfFilterSpec
import com.raven.app.core.model.SmartShelfRule
import com.raven.app.core.model.TagRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartShelfFiltersTest {

    @Test
    fun `tri-state tag cycle transitions IGNORE to INCLUDE to EXCLUDE to IGNORE without overlap`() {
        val initial = SmartShelfFilterSpec()
        assertEquals(SmartShelfTagTriState.IGNORE, initial.tagTriState("tentacles"))

        val included = initial.cycleTagTriState("tentacles")
        assertEquals(SmartShelfTagTriState.INCLUDE, included.tagTriState("tentacles"))
        assertEquals(listOf("tentacles"), included.includeTags)
        assertTrue(included.excludeTags.isEmpty())

        val excluded = included.cycleTagTriState("tentacles")
        assertEquals(SmartShelfTagTriState.EXCLUDE, excluded.tagTriState("tentacles"))
        assertTrue(excluded.includeTags.isEmpty())
        assertEquals(listOf("tentacles"), excluded.excludeTags)

        val reset = excluded.cycleTagTriState("tentacles")
        assertEquals(SmartShelfTagTriState.IGNORE, reset.tagTriState("tentacles"))
        assertTrue(reset.includeTags.isEmpty())
        assertTrue(reset.excludeTags.isEmpty())
    }

    @Test
    fun `deriveFrequentSmartShelfTags ranks by media occurrence and localizes with TagDictionary`() {
        val dict = TagDictionary(mapOf("tentacles" to "触手", "guro" to "猎奇"))
        val cachedTags = mapOf(
            "r34v:1" to listOf(
                TagRef(slug = "tentacles", label = "tentacles"),
                TagRef(slug = "tentacles", label = "tentacles"), // duplicate in same media ignored
                TagRef(slug = "3d", label = "3D"),
            ),
            "r34v:2" to listOf(
                TagRef(slug = "tentacles", label = "tentacles"),
                TagRef(slug = "guro", label = "guro"),
            ),
        )

        val derived = deriveFrequentSmartShelfTags(cachedTags, dict, limit = 10)
        assertEquals("tentacles", derived.first().slug)
        assertEquals("触手", derived.first().label)
        assertEquals(2, derived.first().count)
        assertTrue(derived.any { it.slug == "guro" && it.label == "猎奇" && it.count == 1 })
    }

    @Test
    fun `buildSmartShelfRuleBadges renders combined filterSpec and falls back to legacy rule`() {
        val combined = SmartShelf(
            id = "smart-combined",
            name = "精选组合",
            rule = SmartShelfRule.UNFINISHED,
            filterSpec = SmartShelfFilterSpec(
                includeTags = listOf("cyberpunk", "3d"),
                excludeTags = listOf("guro"),
                siteIds = listOf(SiteId.R34V.value),
                mediaKinds = listOf(MediaKind.VIDEO.name),
                offlineOnly = true,
                completedState = "UNFINISHED",
                updatedWithinDays = 7,
            ),
            createdAt = 1L,
        )
        val combinedBadges = buildSmartShelfRuleBadges(
            smart = combined,
            siteLabel = null,
            siteLabels = mapOf(SiteId.R34V to "R34V"),
        ).map { it.text }

        assertTrue(combinedBadges.contains("组合规则"))
        assertTrue(combinedBadges.contains("R34V"))
        assertTrue(combinedBadges.contains("视频"))
        assertTrue(combinedBadges.contains("仅离线"))
        assertTrue(combinedBadges.contains("未完成"))
        assertTrue(combinedBadges.contains("近 7 天"))
        assertTrue(combinedBadges.contains("含 cyberpunk、3d"))
        assertTrue(combinedBadges.contains("排 1 标签"))

        val legacy = SmartShelf(
            id = "smart-legacy",
            name = "旧版规则",
            rule = SmartShelfRule.RECENT,
            mediaKindFilter = MediaKind.COMIC,
            siteIdFilter = SiteId.NHENTAI,
            createdAt = 1L,
        )
        val legacyBadges = buildSmartShelfRuleBadges(
            smart = legacy,
            siteLabel = "nHentai",
        ).map { it.text }

        assertEquals(listOf("近 30 天新增", "漫画", "nHentai"), legacyBadges)
    }
}
