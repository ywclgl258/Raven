package com.raven.app.feature.library

import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.InboxSourceKind
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SavedSearch
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.UpdateInboxItem
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import com.raven.app.core.database.repository.observeSavedSearch
import com.raven.app.core.database.repository.recordSavedSearchResults
import com.raven.app.core.database.repository.saveSavedSearch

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
            subscriptionRepository = h.subscriptionRepository,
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

    @Test
    fun restoredMultiSiteSearchUsesEvidenceFromPreviousResults() = runTest {
        val a = SiteId.R34V
        val b = SiteId.IWARA
        val h = LibraryTestHarness(mainRule.dispatcher, temp.newFolder())
        val repository = h.subscriptionRepository
        val search = repository.saveSavedSearch(SavedSearch("old", "legacy", siteIds = listOf(a, b), lastCheckedAt = 50))
        val existing = sampleMedia(a, "known")
        repository.upsertInboxItems(listOf(UpdateInboxItem(
            id = "old-result", sourceKind = InboxSourceKind.SAVED_SEARCH, sourceId = search.id,
            sourceLabel = search.name, item = existing, discoveredAt = 49, isRead = true,
        )))
        val newA = sampleMedia(a, "new")
        val oldB = sampleMedia(b, "old")
        val outcome = repository.recordSavedSearchResults(search, setOf(a, b), listOf(existing, newA, oldB), 100)
        assertEquals(1 to true, outcome)
        val inbox = repository.observeInboxBySource(InboxSourceKind.SAVED_SEARCH, search.id).first()
        assertEquals(setOf(newA.compositeKey), inbox.filterNot { it.isRead }.mapTo(mutableSetOf()) { it.item.compositeKey })
    }

    @Test
    fun exclusionOnlyLegacySearchesLeaveTheirBaselinesAndUnreadEntriesUntouched() = runTest {
        val requests = mutableListOf<FeedRequest>()
        val sites = listOf(SiteId.R34V, SiteId.IWARA)
        val plugins = sites.map { site ->
            FakeLibrarySitePlugin(
                descriptor = SiteDescriptor(site, site.value, primaryKind = MediaKind.VIDEO, defaultHost = "fixture.test"),
                feedHandler = { request ->
                    requests += request
                    FeedPage(items = listOf(sampleMedia(site, "unfiltered")))
                },
                searchHandler = { request ->
                    requests += request
                    FeedPage(items = listOf(sampleMedia(site, "filtered")))
                },
                nativeExcludeScopes = setOf(SearchScope.ALL),
            )
        }
        val h = LibraryTestHarness(mainRule.dispatcher, temp.newFolder(), plugins = plugins)
        val repository = h.subscriptionRepository
        val unsupported = listOf(
            SavedSearch("legacy", "Unsupported scope", "-\"tag name\"", SearchScope.TAG, sites.take(1), lastCheckedAt = 50),
            SavedSearch("cross-site", "Unsupported multi-site", siteIds = sites, filters = AdvancedSearchFilters(excludeTags = listOf("tag"))),
        ).map { repository.saveSavedSearch(it) }
        val positiveFilters = AdvancedSearchFilters(includeTags = listOf("wanted"))
        val filtered = repository.saveSavedSearch(SavedSearch(
            "filtered", "Positive filter", "-ignored", SearchScope.TAG, sites.take(1), filters = positiveFilters,
        ))
        val unread = listOf(InboxSourceKind.SAVED_SEARCH, InboxSourceKind.TAG_SUBSCRIPTION).map { kind ->
            UpdateInboxItem(
                id = kind.name, sourceKind = kind, sourceId = unsupported.first().id, sourceLabel = "Existing",
                item = sampleMedia(sites.first(), "existing"), discoveredAt = 49,
            )
        }
        repository.upsertInboxItems(unread)

        val summary = SubscriptionSyncRunner(
            subscriptionRepository = repository, preferencesRepository = h.preferencesRepository,
            siteRegistry = h.siteRegistry, dispatchers = h.dispatchers, clockMs = h.clock,
        ).syncAll(includeTags = false, forceRefresh = true)

        assertEquals(2, summary.skippedSourceCount)
        assertEquals(1, summary.baselinedSourceCount)
        assertEquals(0, summary.newlyDiscoveredCount)
        assertEquals(positiveFilters, requests.single().advancedFilters)
        assertEquals(null, requests.single().query)
        assertEquals("filtered", repository.observeInboxBySource(InboxSourceKind.SAVED_SEARCH, filtered.id).first().single().item.id)
        assertEquals(unread.map { it.id }.toSet(), repository.observeUnreadInbox().first().map { it.id }.toSet())
        assertEquals(unsupported, unsupported.map { repository.observeSavedSearch(it.id).first() })
        assertEquals(listOf(unread.first().id), repository.observeInboxBySource(InboxSourceKind.SAVED_SEARCH, unsupported.first().id).first().map { it.id })
        assertEquals(emptyList<UpdateInboxItem>(), repository.observeInboxBySource(InboxSourceKind.SAVED_SEARCH, unsupported.last().id).first())
    }
}
