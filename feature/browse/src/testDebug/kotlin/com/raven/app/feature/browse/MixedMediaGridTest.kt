package com.raven.app.feature.browse

import android.app.Application
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.raven.app.core.designsystem.theme.RavenTheme
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.sites.video.IwaraSitePlugin
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "w860dp-h1350dp-mdpi")
class MixedMediaGridTest {
    @get:Rule val compose = createComposeRule()

    private val opened = mutableListOf<RavenRoute>()
    private val navigator = object : BrowseNavigator by ScreenshotBrowseNavigator {
        override fun openMedia(item: MediaItem) = super<BrowseNavigator>.openMedia(item)
        override fun openGallery(siteId: SiteId, mediaId: String, url: String, title: String, coverUrl: String) {
            opened += RavenRoute.GalleryDetail(siteId.value, mediaId, url)
        }
        override fun openVideo(siteId: SiteId, mediaId: String, url: String, title: String, coverUrl: String) {
            opened += RavenRoute.VideoDetail(siteId.value, mediaId, url)
        }
    }

    @Test
    fun oldIwaraFavoriteLinksAndSearchCardsOpenTheSameTargets() {
        val plugin = IwaraSitePlugin(object : HttpClientAdapter {
            override suspend fun execute(request: SiteHttpRequest) = error("Unexpected network request")
        }, InMemorySiteSessionStore())
        val gallery = "${IwaraSitePlugin.BASE_URL}/image/42"
        val video = "${IwaraSitePlugin.BASE_URL}/video/42"
        val cards = listOf(
            MediaItem(plugin.id, "42", gallery, MediaKind.PHOTO, "Album"),
            MediaItem(plugin.id, "42", video, MediaKind.VIDEO, "Video"),
        )
        val expected = listOf(RavenRoute.GalleryDetail("iwara", "42", gallery), RavenRoute.VideoDetail("iwara", "42", video))
        cards.forEach { navigator.openSearchResultItem(plugin, it) }
        cards.forEach { navigator.openResolvedLink(requireNotNull(plugin.linkResolver.resolve(it.toFavoriteItem(0).url))) }
        assertEquals(expected + expected, opened)
    }

    @Test
    fun channelCardsWithTheSameIdOpenTheirOwnMediaAndKeepTheNativeScrollAnchor() {
        val site = SiteDescriptor(SiteId.XXCOSPLAY, "Mixed", primaryKind = MediaKind.PHOTO, defaultHost = "mixed.example")
        val album = MediaItem(site.id, "work", "https://mixed.example/albums/work", MediaKind.PHOTO, "Album")
        val clips = (1..2).map { album.copy(kind = MediaKind.VIDEO, title = "Clip $it", url = "${album.url}#video-$it") }
        val state = SiteFeedUiState(site = site, items = listOf(album) + clips)
        var anchor: String? = null
        compose.setContent {
            RavenTheme(uiSoundEffectsEnabled = false) {
                SiteFeedGalleryGrid(state, null, navigator, {}, { id, _ -> anchor = id }, site, remember { mutableStateOf(null) })
            }
        }
        state.items.forEach { compose.onNodeWithText(it.title).performClick() }
        assertEquals(album.id, anchor)
        assertEquals(
            listOf(RavenRoute.GalleryDetail(site.id.value, album.id, album.url)) +
                clips.map { RavenRoute.VideoDetail(site.id.value, it.id, it.url) },
            opened,
        )
    }
}
