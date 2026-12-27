package com.raven.app.feature.browse

import com.raven.app.core.common.RustParsers
import com.raven.app.core.database.datastore.DiscoveryInterest
import com.raven.app.core.database.datastore.DiscoveryScope
import com.raven.app.core.database.datastore.SettingsDataStore
import com.raven.app.core.database.model.ExploreFilterState
import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.SiteRegistry
import app.cash.turbine.test
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.advanceUntilIdle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.Rule

@OptIn(ExperimentalCoroutinesApi::class)
class ExploreInterestsTest {
    @get:Rule val dispatcher = MainDispatcherRule()

    @Test fun albumFallbackCanSaveSiteAndChannelWithoutChangingVideoSelection() = runTest(dispatcher.dispatcher) {
        val h = BrowseTestHarness(dispatcher.dispatcher)
        val id = SiteId.BUONDUA
        val channel = SiteSectionSpec("videos", "视频", mediaKind = MediaKind.VIDEO, fallbackMediaKind = MediaKind.PHOTO)
        val descriptor = SiteDescriptor(id, "Fixture", primaryKind = MediaKind.PHOTO, defaultHost = "fixture.invalid",
            supportedKinds = setOf(MediaKind.PHOTO, MediaKind.VIDEO), sections = listOf(SiteSectionSpec("photos", "图集"), channel))
        var actual = MediaKind.PHOTO
        val plugin = FakeSitePlugin(descriptor, feedHandler = { FeedPage((1..4).map { sampleMediaItem(id, "id-$it", actual) }) })
        val vm = ExploreViewModel(SiteRegistry(listOf(plugin)), h.preferencesRepository, h.historyRepository, h.shelfRepository, h.dispatchers)
        vm.uiState.test {
            advanceUntilIdle()
            vm.selectKind(MediaKind.VIDEO)
            advanceUntilIdle()
            vm.openResults()
            advanceUntilIdle()
            assertEquals(MediaKind.VIDEO, expectMostRecentItem().effectiveMediaKind)
            for (section in listOf(null, channel)) {
                vm.saveInterest(section, null)
                advanceUntilIdle()
                val current = expectMostRecentItem()
                assertEquals(DiscoveryScope(id, MediaKind.PHOTO), current.interests.selection?.scope)
                assertEquals(section?.id, current.interests.selection?.sectionId)
                assertEquals(4, current.interests.cards.size)
                assertTrue(current.interests.selectionLabel.orEmpty().contains(MediaKind.PHOTO.displayLabel()))
            }
            actual = MediaKind.VIDEO
            vm.refresh()
            advanceUntilIdle()
            val restored = expectMostRecentItem()
            assertEquals(MediaKind.VIDEO, restored.items.first().kind)
            assertTrue(restored.interests.cards.all { it.item.kind == MediaKind.PHOTO })
            assertEquals("videos", plugin.feedRequests.last().section)
            vm.saveInterest(null, null)
            advanceUntilIdle()
            assertEquals(DiscoveryScope(id, MediaKind.VIDEO), expectMostRecentItem().interests.selection?.scope)
        }
    }

    private val video = DiscoveryScope(SiteId.R34V, MediaKind.VIDEO)

    @Test
    fun `only distinct matching works meet the shelf minimum and Home overlap sorts last`() {
        fun candidate(id: String, section: String) = DiscoveryCandidate(sampleMediaItem(video.siteId, id, video.kind), section)
        val onHome = candidate("home", "popular")
        val new = (1..5).map { candidate("new-$it", "popular") }
        val wrongSection = candidate("other", "latest")
        val interest = DiscoveryInterest(video, sectionId = "popular")
        val homeKeys = setOf(onHome.item.discoveryWorkKey())

        val insufficient = rankDiscoveryInterests(interest, listOf(onHome, new.first(), new.first(), wrongSection), homeKeys, "Site", "Popular")
        assertTrue(insufficient.isEmpty())

        val shelf = rankDiscoveryInterests(interest, listOf(onHome, wrongSection) + new, homeKeys, "Site", "Popular")
        assertEquals(new.map { it.item.id } + "home", shelf.map { it.item.id })
        assertTrue(shelf.all { it.reason == "兴趣命中 · Popular" })
        assertTrue(rankDiscoveryInterests(interest.copy(enabled = false), new, homeKeys, "Site", "Popular").isEmpty())
    }

    @Test
    fun `tag matching requires real metadata with the chosen namespace and does not count chapters twice`() {
        val comic = DiscoveryScope(SiteId.BAOZIMH, MediaKind.SERIAL_COMIC)
        val chosen = TagRef("tag_slug", namespace = "genre")
        fun candidate(id: String, series: String, tag: TagRef?) = DiscoveryCandidate(
            sampleMediaItem(comic.siteId, id, comic.kind).copy(extra = mapOf("comicId" to series), tags = listOfNotNull(tag)),
        )
        val valid = (1..3).map { candidate("chapter-$it", "series-$it", chosen.copy(slug = "TAG SLUG")) }
        val invalid = listOf(
            candidate("duplicate-chapter", "series-1", chosen),
            candidate("tagless", "other-1", null),
            candidate("wrong-namespace", "other-2", chosen.copy(namespace = "author")),
        )

        val cards = rankDiscoveryInterests(DiscoveryInterest(comic, tag = chosen), valid + invalid, emptySet(), "Site", "Tag")
        assertEquals(valid.map { it.item.id }, cards.map { it.item.id })
        if (RustParsers.available) {
            val interest = DiscoveryInterest(comic, tag = chosen)
            assertEquals(valid, nativeDiscoveryMatches(interest, valid + invalid, emptySet()))
            assertEquals(emptyList<Any>(), nativeDiscoveryMatches(interest, valid.take(2) + invalid, emptySet()))
            val existing = setOf(valid.first().item.discoveryWorkKey())
            assertEquals(valid.drop(1) + valid.first(), nativeDiscoveryMatches(interest, valid + invalid, existing))
        }
    }

    @Test
    fun `scope persists independently and interest can pause then clear`() = runTest {
        val backing = InMemoryPreferencesDataStore()
        val store = SettingsDataStore(backing)
        store.sites.setActiveSiteId(SiteId.HANIME1)
        store.sites.selectDiscoveryScope(video)
        val selectedInterest = DiscoveryInterest(video, "popular")
        store.discovery.setInterest(selectedInterest)
        store.discovery.setInterestEnabled(false)

        val reopened = SettingsDataStore(backing)
        val discovery = reopened.discovery.preferences.first()
        assertEquals(SiteId.HANIME1, reopened.currentSettings().activeSiteId)
        assertEquals(video, discovery.scope)
        assertEquals(selectedInterest.copy(enabled = false), discovery.interest)
        assertFalse(reopened.exportPortableSettings().keys.any { it.startsWith("discovery_") })

        reopened.discovery.setInterestEnabled(true)
        assertEquals(selectedInterest, reopened.discovery.preferences.first().interest)
        reopened.discovery.clearInterest()
        assertNull(reopened.discovery.preferences.first().interest)
    }

    @Test
    fun `global site incognito and hidden sites prevent discovery settings writes`() = runTest {
        val store = SettingsDataStore(InMemoryPreferencesDataStore())
        val interest = DiscoveryInterest(video)
        store.discovery.setInterest(interest)

        store.privacy.setIncognitoMode(true)
        store.discovery.clearInterest()
        store.sites.selectDiscoveryScope(video)
        assertNull(store.discovery.preferences.first().scope)
        assertEquals(interest, store.discovery.preferences.first().interest)

        store.privacy.setIncognitoMode(false)
        store.privacy.setSiteIncognito(video.siteId.value, true)
        store.discovery.setInterestEnabled(false)
        store.sites.selectDiscoveryScope(video)
        assertNull(store.discovery.preferences.first().scope)
        assertEquals(interest, store.discovery.preferences.first().interest)

        store.privacy.setSiteIncognito(video.siteId.value, false)
        store.sites.setSiteHidden(video.siteId, true)
        store.discovery.setInterest(interest.copy(sectionId = "hidden"))
        store.sites.selectDiscoveryScope(video)
        assertNull(store.discovery.preferences.first().scope)
        assertEquals(interest, store.discovery.preferences.first().interest)
    }

    @Test
    fun `advanced filter chip renders the count and omits unsupported language`() {
        val state = ExploreUiState(filter = ExploreFilterState(
            advancedFilters = AdvancedSearchFilters(includeTags = listOf("one")), language = ComicLanguage.CHINESE,
        ))
        assertEquals("高级 · 1", state.exploreFilterLabels().advancedChipLabel)
        assertEquals("高级 · 2", state.copy(supportsLanguageFilter = true).exploreFilterLabels().advancedChipLabel)
    }

    @Test
    fun `dual media discovery opens the actual section and interest actions send no requests`() = runTest(dispatcher.dispatcher) {
        val harness = BrowseTestHarness(dispatcher.dispatcher)
        val photos = SiteSectionSpec("images", "Images", mediaKind = MediaKind.PHOTO)
        val works = (1..4).map { sampleMediaItem(SiteId.IWARA, "image-$it", MediaKind.PHOTO) }
        val site = SiteDescriptor(
            SiteId.IWARA, "Iwara", primaryKind = MediaKind.VIDEO, defaultHost = "example.test",
            supportedKinds = setOf(MediaKind.VIDEO, MediaKind.PHOTO),
            sections = listOf(SiteSectionSpec("videos", "Videos"), photos),
        )
        val plugin = FakeSitePlugin(site, feedHandler = { FeedPage(works) })
        val home = DiscoveryHomeFeed().apply { publish(HomeUiState(activeSite = site, isLoading = false, primaryItems = works.take(1)), null) }
        val vm = ExploreViewModel(
            SiteRegistry(listOf(plugin)), harness.preferencesRepository, harness.historyRepository,
            harness.shelfRepository, harness.dispatchers,
            dependencies = ExploreViewModelDependencies(discoveryHome = home),
        )
        vm.uiState.test {
            advanceUntilIdle()
            assertTrue(plugin.feedRequests.isEmpty())
            vm.selectKind(MediaKind.PHOTO)
            advanceUntilIdle()
            assertEquals(listOf(photos), expectMostRecentItem().availableSections)
            assertTrue(plugin.feedRequests.isEmpty())

            vm.selectSection(photos)
            advanceUntilIdle()
            assertEquals(works, expectMostRecentItem().items)
            assertNull(harness.preferencesRepository.discovery.preferences.first().interest)
            val request = plugin.feedRequests.single()
            assertEquals(photos.id, request.section)
            assertEquals(MediaKind.PHOTO, request.mediaKind)
            assertTrue(request.advancedFilters.isEmpty)

            vm.saveInterest(photos, null)
            advanceUntilIdle()
            vm.closeResults()
            advanceUntilIdle()
            val landing = expectMostRecentItem()
            assertFalse(landing.isBrowsing)
            assertEquals(works.drop(1) + works.first(), landing.interests.cards.map { it.item })
            vm.setInterestEnabled(false)
            advanceUntilIdle()
            val paused = expectMostRecentItem().interests
            assertEquals(photos.id, paused.selection?.sectionId)
            assertTrue(paused.cards.isEmpty())
            assertEquals(listOf(request), plugin.feedRequests)
            cancelAndIgnoreRemainingEvents()
        }
    }
}
