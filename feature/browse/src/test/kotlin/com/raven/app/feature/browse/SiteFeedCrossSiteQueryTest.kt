package com.raven.app.feature.browse

import com.raven.app.core.model.SearchScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SiteFeedCrossSiteQueryTest {
    @Test
    fun prefersReadableTitleForAuthorAndSlugForTags() {
        assertEquals("Alice", resolveSiteFeedCrossSiteQuery(SearchScope.AUTHOR, "creator-42", "Alice"))
        assertEquals("creator-42", resolveSiteFeedCrossSiteQuery(SearchScope.AUTHOR, "creator-42", "  "))
        assertEquals("mecha", resolveSiteFeedCrossSiteQuery(SearchScope.TAG, "mecha", "机甲"))
        assertEquals("saber", resolveSiteFeedCrossSiteQuery(SearchScope.CHARACTER, "saber", "阿尔托莉雅"))
        assertNull(resolveSiteFeedCrossSiteQuery(SearchScope.ALL, null, "最新更新"))
        assertNull(resolveSiteFeedCrossSiteQuery(SearchScope.TAG, "   ", "标签"))
    }
}
