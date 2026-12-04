package com.raven.app

import androidx.test.core.app.ActivityScenario
import com.raven.app.core.database.model.BrowsePosition
import com.raven.app.core.database.repository.BrowsePositionRepository
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.database.repository.SearchHistoryRepository
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeatureTutorialIds
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.HomeFeed
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.GallerySource
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.feature.browse.HomeViewModel
import kotlinx.coroutines.runBlocking
import org.koin.core.context.GlobalContext
import org.koin.dsl.module

internal class BrowseFixture(private val failLaterHomePage: Boolean) : SitePlugin, FeedSource, SearchSource, GallerySource {
    override val descriptor = SiteDescriptor(
        id = SITE_ID,
        displayName = "Browse position fixture",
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

    override suspend fun loadHome(language: ComicLanguage) = HomeFeed(id, primaryFeedPage = page("Home", 1))
    override suspend fun loadFeed(request: FeedRequest): FeedPage {
        check(request.page <= 2) { "Fixture pagination failed" }
        return page("Home", request.page)
    }
    override suspend fun search(request: FeedRequest) = page(request.query ?: "First", request.page)

    override suspend fun loadGalleryDetail(url: String): GalleryDetail {
        val (prefix, page, index) = url.substringAfterLast('/').split('-')
        return GalleryDetail(item(prefix, page.toInt(), index.toInt()), pageCount = 1)
    }

    override suspend fun loadGalleryPage(detail: GalleryDetail, pageIndex: Int, forceReload: Boolean): GalleryPage =
        error("The test opens the detail without opening a reader page")

    override suspend fun resolvePageImage(pageUrl: String, preferOriginal: Boolean, forceReload: Boolean): GalleryPage =
        error("The test opens the detail without opening a reader page")

    private fun page(prefix: String, number: Int): FeedPage {
        val hasMore = number == 1 || (failLaterHomePage && prefix == "Home")
        return FeedPage(
            items = (1..20).map { item(prefix, number, it) },
            nextPage = (number + 1).takeIf { hasMore },
            hasMore = hasMore,
        )
    }

    private fun item(prefix: String, page: Int, index: Int): MediaItem {
        val key = "$prefix-$page-$index"
        return MediaItem(id, key, "https://example.test/$key", MediaKind.COMIC, "$prefix $page:$index")
    }

    companion object {
        val SITE_ID = SiteId.of("browse-position-test")
    }
}

internal fun withBrowseFixture(
    failLaterHomePage: Boolean = false,
    test: (ActivityScenario<MainActivity>) -> Unit,
) {
    val koin = GlobalContext.get()
    val original = koin.get<SiteRegistry>()
    val preferences = koin.get<PreferencesRepository>()
    val positions = koin.get<BrowsePositionRepository>()
    val searchHistory = koin.get<SearchHistoryRepository>()
    val originalSettings = runBlocking { preferences.currentSettings() }
    val fixture = BrowseFixture(failLaterHomePage)
    val fixtureRegistry = SiteRegistry(listOf(fixture))
    koin.loadModules(listOf(module { single { fixtureRegistry } }))
    try {
        runBlocking {
            preferences.setActiveSiteId(fixture.id)
            preferences.markTutorialsSeen(FeatureTutorialIds.ALL)
            preferences.consumeSiteSwitchTutorial()
            // Keep the independent resume banner present throughout the home round trips.
            val key = HomeViewModel.homePositionKey(fixture.id, ComicLanguage.ALL)
            positions.save(BrowsePosition(key, fixture.id, "Home-2-19", 2, "", 0L))
        }
        ActivityScenario.launch(MainActivity::class.java).use(test)
    } finally {
        koin.loadModules(listOf(module { single { original } }))
        runBlocking {
            positions.clearBySite(fixture.id)
            searchHistory.clearSite(fixture.id)
            preferences.setActiveSiteId(originalSettings.activeSiteId)
            preferences.resetAllTutorials()
            preferences.markTutorialsSeen(originalSettings.seenTutorials)
            if (originalSettings.siteSwitchTutorialSeen) preferences.consumeSiteSwitchTutorial()
        }
    }
}
