package com.raven.app.feature.browse

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.ViewRootForTest
import androidx.core.view.drawToBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import com.raven.app.core.database.datastore.DiscoveryScope
import com.raven.app.core.designsystem.component.LocalRavenImageRequestDecorator
import com.raven.app.core.designsystem.theme.RavenTheme
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.featuredSections
import com.raven.app.sites.gallery.CosersloveSitePlugin
import java.io.File
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.single
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "w400dp-h640dp-night-mdpi")
@OptIn(ExperimentalCoroutinesApi::class)
class CosersloveChannelInteractionTest {
    @get:Rule val compose = createComposeRule()
    private val harness = BrowseTestHarness(UnconfinedTestDispatcher())
    private val video = "11111111-1111-5111-8111-111111111111"
    private val album = "22222222-2222-5222-8222-222222222222"
    private val image = "33333333-3333-5333-8333-333333333333"
    private val cover = "https://img.coserslove.com/pic/$album/$image/md.avif"
    private val playlist = "https://img.coserslove.com/videos/$video/abc/master.m3u8"
    private val base = "https://coserslove.com"
    private var fallback = false
    private val site = CosersloveSitePlugin(object : HttpClientAdapter {
        override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse {
            val body = when (request.url) {
                "$base/sitemaps/videos.xml" -> {
                    if (fallback) throw SiteException.Network("offline")
                    """<urlset xmlns:video="http://www.google.com/schemas/sitemap-video/1.1"><url>
                        <loc>$base/video/$video</loc><video:video><video:thumbnail_loc>$cover</video:thumbnail_loc>
                        <video:title>Night Sky</video:title><video:content_loc>$playlist</video:content_loc>
                        </video:video></url></urlset>"""
                }
                "$base/albums/with-video" -> """<article class="masonry-item"><a href="/video/$video">
                    <img src="$cover" alt="Harbor Album"></a></article>"""
                "$base/album/$album" -> """<h1>Harbor Album</h1><img src="$cover">"""
                "$base/api/reading/continue" -> """{"ids":["$image"]}"""
                else -> error("Unexpected fixture path")
            }
            return SiteHttpResponse(200, request.url, body = body.toByteArray())
        }
    })
    private val registry = SiteRegistry(listOf(site))
    private var feed by mutableStateOf<SiteFeedViewModel?>(null)
    private val opened = mutableListOf<Triple<MediaKind, String, String>>()
    private val navigator = object : BrowseNavigator by ScreenshotBrowseNavigator {
        override fun openSiteFeed(route: RavenRoute.SiteFeed) {
            feed = with(harness) {
                SiteFeedViewModel(route, registry, preferencesRepository, historyRepository, shelfRepository,
                    subscriptionRepository, dispatchers)
            }
        }
        override fun openMedia(item: MediaItem) = super<BrowseNavigator>.openMedia(item)
        override fun openVideo(siteId: SiteId, mediaId: String, url: String, title: String, coverUrl: String) {
            assertEquals(site.id, siteId)
            opened += Triple(MediaKind.VIDEO, mediaId, url)
        }
        override fun openGallery(siteId: SiteId, mediaId: String, url: String) {
            assertEquals(site.id, siteId)
            opened += Triple(MediaKind.PHOTO, mediaId, url)
        }
    }

    @Test fun albumInterestSheetUsesActualContentWhileSelectionRemainsVideo() {
        fallback = true
        val explore = with(harness) {
            runBlocking { preferencesRepository.sites.selectDiscoveryScope(DiscoveryScope(site.id, MediaKind.VIDEO)) }
            ExploreViewModel(registry, preferencesRepository, historyRepository, shelfRepository, dispatchers)
        }
        compose.setContent {
            val state by explore.uiState.collectAsState()
            RavenTheme(reduceMotion = true, uiSoundEffectsEnabled = false) {
                ExploreInterestSheet(state, ExploreDiscoveryActions(onSaveInterest = explore::saveInterest)) {}
            }
        }
        compose.runOnIdle { explore.openResults() }
        val label = MediaKind.PHOTO.displayLabel()
        compose.onNodeWithText("加入兴趣 · ${site.descriptor.displayName} · $label").assertIsDisplayed()
        val channel = compose.onNodeWithText("加入栏目 · 视频 · $label").assertIsDisplayed()
        val output = File("build/outputs/coserslove/interest-gallery.png")
        requireNotNull(output.parentFile).mkdirs()
        val sheet = compose.onNodeWithTag("explore_interest_sheet").assertIsDisplayed().fetchSemanticsNode()
        val capture = compose.runOnIdle {
            val window = (sheet.root as ViewRootForTest).view.drawToBitmap()
            Bitmap.createBitmap(window, 0, window.height - sheet.size.height, window.width, sheet.size.height)
        }
        output.outputStream().use { check(capture.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        channel.performClick()
        compose.runOnIdle {
            assertEquals(MediaKind.VIDEO, explore.uiState.value.effectiveMediaKind)
            assertEquals(DiscoveryScope(site.id, MediaKind.PHOTO), explore.uiState.value.interests.selection?.scope)
        }
    }

    @Test fun shortcutVideo() = exercise(fromHome = true, offline = false)
    @Test fun shortcutAlbum() = exercise(fromHome = true, offline = true)
    @Test fun discoverVideo() = exercise(fromHome = false, offline = false)
    @Test fun discoverAlbum() = exercise(fromHome = false, offline = true)

    private fun exercise(fromHome: Boolean, offline: Boolean) {
        fallback = offline
        val explore = if (fromHome) null else with(harness) {
            runBlocking { preferencesRepository.sites.selectDiscoveryScope(DiscoveryScope(site.id, MediaKind.VIDEO)) }
            ExploreViewModel(registry, preferencesRepository, historyRepository, shelfRepository, dispatchers)
        }
        val bitmap = Bitmap.createBitmap(160, 100, Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.DKGRAY) }
        compose.setContent {
            RavenTheme(reduceMotion = true, uiSoundEffectsEnabled = false) {
                CompositionLocalProvider(LocalRavenImageRequestDecorator provides { builder, _ -> builder.data(bitmap) }) {
                    val current = feed
                    if (explore != null) {
                        val state by explore.uiState.collectAsState()
                        ExploreDiscoveryFeed(
                            explore.filterActions(state), ExploreFeedActions(explore::refresh, explore::loadNextPage, explore::saveBrowsePosition),
                            state, navigator, null, {}, rememberExploreOverlays(site.id), state.activeSite, state.exploreFilterLabels(),
                        )
                    } else if (current == null) {
                        HomeChannelShortcuts(site.id, HomeUiState(featuredSections = site.featuredSections()), navigator)
                    } else {
                        SiteFeedScreen(current.route, navigator, viewModel = current)
                    }
                }
            }
        }
        if (explore != null) {
            compose.runOnIdle { explore.openResults() }
            compose.runOnIdle {
                assertEquals(MediaKind.VIDEO, explore.uiState.value.effectiveMediaKind)
                assertEquals("videos", explore.uiState.value.requestedSectionSpec?.id)
            }
        } else {
            compose.onNodeWithTag("home_channel_videos").performClick()
            assertEquals("videos", feed?.route?.category)
        }
        val type = if (offline) "gallery" else "video"
        compose.onNodeWithTag("browse_${type}_grid").assertIsDisplayed()
        if (offline) compose.onNodeWithText("含视频").assertIsDisplayed()
        val origin = if (fromHome) "channel" else "explore"
        val output = File("build/outputs/coserslove/$origin-$type.png")
        requireNotNull(output.parentFile).mkdirs()
        val capture = compose.onRoot().captureToImage().asAndroidBitmap()
        output.outputStream().use { check(capture.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        compose.onNodeWithText(if (offline) "Harbor Album" else "Night Sky").performClick()
        val target = opened.single()
        runBlocking {
            if (offline) {
                assertEquals(Triple(MediaKind.PHOTO, album, "$base/album/$album"), target)
                assertEquals(cover, site.gallerySource.loadGalleryDetail(target.third).pages.single().thumbUrl)
            } else {
                assertEquals(Triple(MediaKind.VIDEO, video, "$base/video/$video"), target)
                assertEquals(playlist, site.videoSource.playbackDetails(target.third).single().streams.single().url)
            }
        }
    }
}
