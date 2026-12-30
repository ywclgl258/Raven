package com.raven.app

import androidx.test.core.app.ActivityScenario
import com.raven.app.core.database.model.BrowsePosition
import com.raven.app.core.database.repository.BrowsePositionRepository
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.database.repository.SearchHistoryRepository
import com.raven.app.core.model.AdvancedFilterField
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeatureTutorialIds
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.HomeFeed
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.GallerySource
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.feature.browse.FeedPageSnapshotStore
import com.raven.app.feature.browse.HomeFeedSnapshotStore
import com.raven.app.feature.browse.HomeViewModel
import com.raven.app.feature.browse.SiteFeedPageCache
import kotlinx.coroutines.runBlocking
import org.koin.core.context.GlobalContext
import org.koin.dsl.module

internal class BrowseFixture(
    private val failLaterHomePage: Boolean = false,
    siteId: SiteId = SITE_ID,
    displayName: String = "Browse position fixture",
    private val recommendationsOnly: Boolean = false,
    private val homeFailure: () -> Throwable? = { null },
    private val onSearch: (FeedRequest) -> Unit = {},
    private val beforeDetail: suspend () -> Unit = {},
) : SitePlugin, FeedSource, SearchSource, GallerySource {
    override val descriptor = SiteDescriptor(
        id = siteId,
        displayName = displayName,
        primaryKind = MediaKind.COMIC,
        defaultHost = "example.test",
        sections = listOf(SiteSectionSpec(id = "country", title = "国漫", category = "country")),
        capabilities = buildSet {
            add(SiteCapability.SEARCH)
            if (failLaterHomePage) add(SiteCapability.LANGUAGE_FILTER)
        },
    )
    override val feedSource = this
    override val searchSource = this
    override val gallerySource = this
    override val supportedScopes = setOf(SearchScope.ALL, SearchScope.TAG)
    override val supportedFilters = setOf(AdvancedFilterField.LANGUAGE)
    override fun supportedSearchSorts(scope: SearchScope) = listOf(FeedSort.RELEVANCE, FeedSort.NEWEST)

    override suspend fun loadHome(language: ComicLanguage): HomeFeed {
        homeFailure()?.let { throw it }
        if (recommendationsOnly) return HomeFeed(id, heroItems = page("Home", 1).items)
        return HomeFeed(id, primaryFeedPage = page("Home", 1))
    }
    override suspend fun loadFeed(request: FeedRequest): FeedPage {
        check(request.page <= 2) { "Fixture pagination failed" }
        return page("Home", request.page)
    }
    override suspend fun search(request: FeedRequest): FeedPage {
        onSearch(request)
        return page(request.query ?: "First", request.page)
    }

    override suspend fun loadGalleryDetail(url: String): GalleryDetail {
        beforeDetail()
        val (prefix, page, index) = url.substringAfterLast('/').split('-')
        return GalleryDetail(item(prefix, page.toInt(), index.toInt(), id), pageCount = 1)
    }

    override suspend fun loadGalleryPage(detail: GalleryDetail, pageIndex: Int, forceReload: Boolean): GalleryPage =
        error("The test opens the detail without opening a reader page")

    override suspend fun resolvePageImage(pageUrl: String, preferOriginal: Boolean, forceReload: Boolean): GalleryPage =
        error("The test opens the detail without opening a reader page")

    private fun page(prefix: String, number: Int): FeedPage {
        val hasMore = number == 1 || (failLaterHomePage && prefix == "Home")
        return FeedPage(
            items = (1..20).map { item(prefix, number, it, id) },
            nextPage = (number + 1).takeIf { hasMore },
            hasMore = hasMore,
        )
    }

    companion object {
        val SITE_ID = SiteId.of("browse-position-test")

        fun item(prefix: String, page: Int, index: Int, siteId: SiteId = SITE_ID): MediaItem {
            val key = "$prefix-$page-$index"
            return MediaItem(siteId, key, "https://example.test/$key", MediaKind.COMIC, "$prefix $page:$index", dateLabel = "2026-05-08")
        }
    }
}

internal fun withBrowseFixture(
    failLaterHomePage: Boolean = false,
    fixture: SitePlugin = BrowseFixture(failLaterHomePage),
    additionalSites: List<BrowseFixture> = emptyList(),
    seedResumeBanner: Boolean = true,
    beforeLaunch: () -> Unit = {},
    test: (ActivityScenario<MainActivity>) -> Unit,
) {
    val koin = GlobalContext.get()
    val original = koin.get<SiteRegistry>()
    val preferences = koin.get<PreferencesRepository>()
    val positions = koin.get<BrowsePositionRepository>()
    val searchHistory = koin.get<SearchHistoryRepository>()
    val originalSettings = runBlocking { preferences.currentSettings() }
    val fixtures = listOf(fixture) + additionalSites
    val fixtureRegistry = SiteRegistry(fixtures)
    // Keep cache hits within a scenario, but never reuse feeds from a previous fixture run.
    fun clearFixtureFeeds() = fixtures.forEach { site ->
        koin.get<HomeFeedSnapshotStore>().clearSite(site.id.value)
        koin.get<FeedPageSnapshotStore>().clearSite(site.id.value)
        koin.get<SiteFeedPageCache>().clearSite(site.id)
    }
    clearFixtureFeeds()
    koin.loadModules(listOf(module { single { fixtureRegistry } }))
    try {
        runBlocking {
            preferences.sites.setActiveSiteId(fixture.id)
            if (additionalSites.isNotEmpty()) preferences.sites.setCrossSearchSiteIds(emptyList())
            preferences.tutorials.markTutorialsSeen(FeatureTutorialIds.ALL)
            preferences.tutorials.consumeSiteSwitchTutorial()
            // Keep the independent resume banner present throughout the home round trips.
            if (seedResumeBanner) {
                val key = HomeViewModel.homePositionKey(fixture.id, ComicLanguage.ALL)
                positions.save(BrowsePosition(key, fixture.id, "Home-2-19", 2, "", 0L))
            }
        }
        beforeLaunch()
        ActivityScenario.launch(MainActivity::class.java).use(test)
    } finally {
        koin.loadModules(listOf(module { single { original } }))
        runBlocking {
            fixtures.forEach { site ->
                positions.clearBySite(site.id)
                searchHistory.clearSite(site.id)
            }
            if (additionalSites.isNotEmpty()) preferences.sites.setCrossSearchSiteIds(originalSettings.crossSearchSiteIds)
            preferences.sites.setActiveSiteId(originalSettings.activeSiteId)
            preferences.tutorials.resetAllTutorials()
            preferences.tutorials.markTutorialsSeen(originalSettings.seenTutorials)
            if (originalSettings.siteSwitchTutorialSeen) preferences.tutorials.consumeSiteSwitchTutorial()
        }
        clearFixtureFeeds()
    }
}
