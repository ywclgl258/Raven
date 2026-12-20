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
import com.raven.app.sites.gallery.PixiBBSitePlugin
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * PixiBB（G12）：同一查询返回图集与视频的混合结果时，单站搜索必须按卡片真实类型渲染，
 * 且点击分别进入 ResolvedLink.Gallery（图集详情）与 ResolvedLink.Video（视频播放）目标。
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "w860dp-h1350dp-mdpi")
class SearchMixedKindResultsTest {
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

    private fun pixiState(items: List<MediaItem>) = SearchUiState(
        activeSite = pix.descriptor,
        query = "red tree",
        submittedQuery = "red tree",
        hasSearchedSingleSite = true,
        singleSiteItems = items,
    )

    @Test
    fun mixedSearchResultsRenderEachCardByItsRealKindAndOpenTheirOwnTargets() {
        val photo = MediaItem(
            pix.id, "cosplay.pixibb.com:forest", "https://cosplay.pixibb.com/forest/", MediaKind.PHOTO,
            "Red Tree Set", pageCount = 12, coverAspectRatio = 0.72f,
        )
        val clip = MediaItem(
            pix.id, "cosplay.pixibb.com:forest:videos", "https://cosplay.pixibb.com/forest/videos/",
            MediaKind.VIDEO, "Red Tree Clip", durationSeconds = 240, coverAspectRatio = 1.78f,
        )
        compose.setContent {
            RavenTheme(uiSoundEffectsEnabled = false) {
                SingleSiteResultsBody(
                    uiState = pixiState(listOf(photo, clip)),
                    activePlugin = pix,
                    navigator = navigator,
                    onRetry = {},
                    onLoadMore = {},
                    onItemLongClick = {},
                )
            }
        }
        // 两种真实类型同屏出现：视频卡与图集卡各有自己的卡片标签。
        compose.onNodeWithTag("raven_video_card_${clip.id}").assertIsDisplayed()
        compose.onNodeWithTag("raven_gallery_card_${photo.id}").assertIsDisplayed()
        compose.onNodeWithText("Red Tree Clip").assertIsDisplayed()
        compose.onNodeWithText("Red Tree Set").assertIsDisplayed()
        compose.onNodeWithTag("raven_gallery_card_${photo.id}").performClick()
        compose.onNodeWithTag("raven_video_card_${clip.id}").performClick()
        assertEquals(
            listOf(
                RavenRoute.GalleryDetail(pix.id.value, photo.id, photo.url),
                RavenRoute.VideoDetail(pix.id.value, clip.id, clip.url),
            ),
            opened,
        )
    }
}
