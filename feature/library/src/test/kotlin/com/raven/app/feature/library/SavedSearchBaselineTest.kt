package com.raven.app.feature.library

import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.InboxSourceKind
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SavedSearch
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SavedSearchBaselineTest {
    @get:Rule val mainRule = MainDispatcherRule()
    @get:Rule val temp = TemporaryFolder()

    @Test
    fun recoveredSiteBaselinesOldItemsWhileAnAlreadyCheckedSiteDeliversNewItems() = runTest {
        var round = 1
        val a = SiteId.R34V
        val b = SiteId.IWARA
        val plugins = listOf(a, b).map { site ->
            FakeLibrarySitePlugin(
                descriptor = SiteDescriptor(site, site.value, primaryKind = MediaKind.VIDEO, defaultHost = "fixture.test"),
                searchHandler = {
                    if (site == b && round == 1) throw java.io.IOException("fixture unavailable")
                    val items = when {
                        site == b -> listOf(sampleMedia(b, "existing"))
                        round > 1 -> listOf(sampleMedia(a, "new"))
                        else -> emptyList()
                    }
                    FeedPage(items = items)
                },
            )
        }
        val h = LibraryTestHarness(mainRule.dispatcher, temp.newFolder(), plugins = plugins)
        h.subscriptionRepository.saveSavedSearch(SavedSearch("search", "test", query = "test", siteIds = listOf(a, b)))
        fun runner() = SubscriptionSyncRunner(
            subscriptionRepository = h.subscriptionRepository, blockedTermsRepository = h.blockedTermsRepository,
            preferencesRepository = h.preferencesRepository, siteRegistry = h.siteRegistry,
            dispatchers = h.dispatchers, clockMs = h.clock,
        )
        assertEquals(0, runner().syncAll(forceRefresh = true).newlyDiscoveredCount)
        assertEquals(listOf(a), h.subscriptionRepository.observeSavedSearch("search").first()?.baselinedSiteIds)
        round++
        assertEquals(1, runner().syncAll(forceRefresh = true).newlyDiscoveredCount)
        val rows = h.subscriptionRepository.observeInboxBySource(InboxSourceKind.SAVED_SEARCH, "search").first()
        assertEquals(mapOf("existing" to true, "new" to false), rows.associate { it.item.id to it.isRead })
        assertEquals(0, runner().syncAll(forceRefresh = true).newlyDiscoveredCount)
    }
}
