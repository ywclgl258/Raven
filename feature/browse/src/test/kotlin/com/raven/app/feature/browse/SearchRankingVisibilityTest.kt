package com.raven.app.feature.browse

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchRankingVisibilityTest {
    @Test
    fun `site tag ranking is single-site only`() {
        assertTrue(shouldShowSiteTagRanking(SearchMode.SINGLE_SITE, hasRanking = true))
        assertFalse(shouldShowSiteTagRanking(SearchMode.CROSS_SITE, hasRanking = true))
    }

    @Test
    fun `missing ranking stays hidden in both modes`() {
        assertFalse(shouldShowSiteTagRanking(SearchMode.SINGLE_SITE, hasRanking = false))
        assertFalse(shouldShowSiteTagRanking(SearchMode.CROSS_SITE, hasRanking = false))
    }
}
