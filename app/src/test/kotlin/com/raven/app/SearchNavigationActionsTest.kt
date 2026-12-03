package com.raven.app

import com.raven.app.core.designsystem.component.RavenTopDestination
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteId
import org.junit.Assert.assertEquals
import org.junit.Test

class SearchNavigationActionsTest {
    @Test
    fun onlyDefaultSearchRestoresTheTopLevelTab() {
        val topLevel = mutableListOf<RavenTopDestination>()
        val pushed = mutableListOf<RavenRoute.Search>()
        val siteSearch = RavenRoute.Search(sourceSiteId = SiteId.NHENTAI.value)
        val savedSearch = RavenRoute.Search(savedSearchId = "saved-filters")

        for (route in listOf(RavenRoute.Search(), siteSearch, savedSearch)) {
            openSearchRoute(route, selectTopDestination = { topLevel += it }, navigate = { pushed += it })
        }

        assertEquals(listOf(RavenTopDestination.SEARCH), topLevel)
        assertEquals(listOf(siteSearch, savedSearch), pushed)
    }
}
