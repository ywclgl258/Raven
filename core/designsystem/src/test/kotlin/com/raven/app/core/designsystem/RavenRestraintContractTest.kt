package com.raven.app.core.designsystem

import com.raven.app.core.designsystem.component.RAVEN_DEFAULT_COLLAPSED_TAG_COUNT
import com.raven.app.core.designsystem.component.RavenTopBannerItem
import com.raven.app.core.designsystem.component.buildMediaMetadataLine
import com.raven.app.core.designsystem.component.heroMetadata
import com.raven.app.core.designsystem.component.resolveHeroMaxPills
import com.raven.app.core.designsystem.component.selectTopBanner
import com.raven.app.core.designsystem.theme.RavenSpacing
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Verifies v3.2 visual restraint invariants: spacing hierarchy, tag collapse budget,
 * hero/card metadata caps, and single-banner arbitration.
 */
class RavenRestraintContractTest {
    @Test
    fun spacingHierarchyEnforcesClearBreathingRoom() {
        assertTrue("Section spacing must be >= 2x Item spacing", RavenSpacing.Section >= RavenSpacing.Item * 2)
        assertTrue("GridRow spacing must exceed Item horizontal spacing", RavenSpacing.GridRow > RavenSpacing.Item)
        assertTrue("PageBottom must provide at least Section clearance", RavenSpacing.PageBottom >= RavenSpacing.Section)
    }

    @Test
    fun defaultCollapsedTagBudgetIsEight() {
        assertEquals(8, RAVEN_DEFAULT_COLLAPSED_TAG_COUNT)
    }

    @Test
    fun topBannerArbitrationSelectsSingleHighestPriorityBanner() {
        assertNull(selectTopBanner(emptyList()))
        val picked = selectTopBanner(
            listOf(
                RavenTopBannerItem(key = "tutorial", priority = 1) {},
                RavenTopBannerItem(key = "restore", priority = 0) {},
            ),
        )
        assertEquals("restore", picked?.key)
    }

    @Test
    fun heroMaxPillsAndMetadataRemainCompact() {
        assertEquals(3, resolveHeroMaxPills(fontScale = 1.0f, screenHeightDp = 840))
        assertEquals(2, resolveHeroMaxPills(fontScale = 1.5f, screenHeightDp = 840))
        assertEquals(2, resolveHeroMaxPills(fontScale = 1.0f, screenHeightDp = 500))

        val richItem = MediaItem(
            siteId = SiteId("demo"),
            id = "1",
            url = "https://example.com/1",
            kind = MediaKind.VIDEO,
            title = "Demo",
            durationSeconds = 95,
            views = 12_500,
            rating = 4.8f,
            dateLabel = "2026-01-01",
            language = "中文",
            author = AuthorRef(id = "a1", name = "Author"),
            tags = listOf(TagRef("tag1"), TagRef("tag2"), TagRef("tag3")),
        )
        val heroPills = heroMetadata(richItem).take(resolveHeroMaxPills(1.0f, 840))
        assertEquals(3, heroPills.size)
        assertEquals(listOf("01:35", "4.8★", "Author"), heroPills)

        val cardSegments = buildMediaMetadataLine(richItem).split(" · ")
        assertTrue("Card metadata should contain at most 2 segments", cardSegments.size <= 2)
        assertEquals(listOf("Author", "12.5K 次"), cardSegments)
    }
}
