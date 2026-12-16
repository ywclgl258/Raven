package com.raven.app.feature.browse

import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import org.junit.Assert.assertEquals
import org.junit.Test

class AnimeCategoryTest {
    @Test
    fun eachVideoSiteBelongsToExactlyOneSectionBesidesAll() {
        SiteId.VIDEO_SITES.forEach { id ->
            val site = SiteDescriptor(id, id.value, primaryKind = MediaKind.VIDEO, defaultHost = "")
            val expected = when {
                id in SiteId.ANIME_SITES -> SiteSwitcherCategory.ANIME
                id in SiteId.AV_SITES -> SiteSwitcherCategory.AV
                else -> SiteSwitcherCategory.VIDEO
            }
            assertEquals(listOf(SiteSwitcherCategory.ALL, expected), SiteSwitcherCategory.entries.filter { it.includes(site) })
        }
    }
}
