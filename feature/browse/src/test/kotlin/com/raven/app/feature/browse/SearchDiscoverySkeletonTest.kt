package com.raven.app.feature.browse

import com.raven.app.core.model.SearchHistoryEntry
import com.raven.app.core.model.SavedSearch
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteId
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchDiscoverySkeletonTest {
    @Test
    fun `discovery skeleton shows only while loading and nothing cached is available`() {
        assertTrue(shouldShowDiscoverySkeleton(SearchUiState(isLoadingDiscovery = true)))
        assertFalse(shouldShowDiscoverySkeleton(SearchUiState(isLoadingDiscovery = false)))
    }

    @Test
    fun `cached discovery content suppresses the loading skeleton`() {
        val history = SearchUiState(
            isLoadingDiscovery = true,
            searchHistory = listOf(SearchHistoryEntry(siteId = SiteId.GLOBAL, query = "q", scope = SearchScope.ALL, searchedAt = 1L)),
        )
        assertFalse(shouldShowDiscoverySkeleton(history))
        val saved = SearchUiState(
            isLoadingDiscovery = true,
            savedSearches = listOf(SavedSearch("id", "name", siteIds = emptyList())),
        )
        assertFalse(shouldShowDiscoverySkeleton(saved))
    }
}
