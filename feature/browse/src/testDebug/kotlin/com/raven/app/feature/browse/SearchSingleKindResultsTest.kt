package com.raven.app.feature.browse

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.raven.app.core.designsystem.theme.RavenTheme
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.sites.gallery.PixiBBSitePlugin
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * PixiBB（G12）：单站搜索只返回一类结果时，网格也必须按条目的真实类型选择，
 * 而不是按请求的 effectiveMediaKind —— 全视频查询不得渲染成图集卡，反之亦然。
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "w860dp-h1350dp-mdpi")
class SearchSingleKindResultsTest {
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

    private val pix = PixiBBSitePlugin(object : HttpClientAdapter {
        override suspend fun execute(request: SiteHttpRequest) = error("Unexpected network request")
    })

    private fun state(items: List<MediaItem>, mediaKind: MediaKind? = null) = SearchUiState(
        activeSite = pix.descriptor,
        mediaKind = mediaKind,
        query = "red tree",
        submittedQuery = "red tree",
        hasSearchedSingleSite = true,
        singleSiteItems = items,
    )

    @Test
    fun videoOnlyResultsRenderAsVideoCardsEvenWhenEffectiveKindIsTheDefaultPhoto() {
        val clip = MediaItem(
            pix.id, "cosplay.pixibb.com:forest:videos", "https://cosplay.pixibb.com/forest/videos/",
            MediaKind.VIDEO, "Red Tree Clip", durationSeconds = 240,
        )
        compose.setContent {
            RavenTheme(uiSoundEffectsEnabled = false) {
                SingleSiteResultsBody(state(listOf(clip)), pix, navigator, {}, {}, {})
            }
        }
        compose.onNodeWithTag("browse_video_grid").assertIsDisplayed()
        compose.onNodeWithTag("raven_video_card_${clip.id}").assertIsDisplayed()
        compose.onNodeWithTag("raven_gallery_card_${clip.id}").assertDoesNotExist()
        compose.onNodeWithTag("raven_video_card_${clip.id}").performClick()
        assertEquals(listOf(RavenRoute.VideoDetail(pix.id.value, clip.id, clip.url)), opened)
    }

    @Test
    fun galleryOnlyResultsRenderAsGalleryCardsEvenWhenEffectiveKindIsVideo() {
        val photo = MediaItem(
            pix.id, "cosplay.pixibb.com:forest", "https://cosplay.pixibb.com/forest/",
            MediaKind.PHOTO, "Red Tree Set", pageCount = 12,
        )
        compose.setContent {
            RavenTheme(uiSoundEffectsEnabled = false) {
                SingleSiteResultsBody(state(listOf(photo), mediaKind = MediaKind.VIDEO), pix, navigator, {}, {}, {})
            }
        }
        compose.onNodeWithTag("browse_gallery_grid").assertIsDisplayed()
        compose.onNodeWithTag("raven_gallery_card_${photo.id}").assertIsDisplayed()
        compose.onNodeWithTag("raven_video_card_${photo.id}").assertDoesNotExist()
        compose.onNodeWithText("Red Tree Set").assertIsDisplayed()
        compose.onNodeWithTag("raven_gallery_card_${photo.id}").performClick()
        assertEquals(listOf(RavenRoute.GalleryDetail(pix.id.value, photo.id, photo.url)), opened)
    }
}
