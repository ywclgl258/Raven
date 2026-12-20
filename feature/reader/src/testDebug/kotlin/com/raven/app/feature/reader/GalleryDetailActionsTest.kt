package com.raven.app.feature.reader

import android.app.Application
import android.content.ContextWrapper
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.AnnotatedString
import androidx.test.core.app.ActivityScenario
import com.raven.app.core.designsystem.component.RavenDetailDescription
import com.raven.app.core.designsystem.theme.RavenTheme
import com.raven.app.core.model.SiteId
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "zh-w360dp-mdpi")
class GalleryDetailActionsTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun localShareOmitsTheUriAndHidesBrowser() = checkActions(SiteId.LOCAL, "file:///private/book.cbz")

    @Test fun webWorkSharesItsLinkAndOpensTheBrowser() = checkActions(SiteId("gallery-test"), "https://example.org/book")

    @Test fun missingChaptersOfferSearchAndKeepAvailableOfflinePages() {
        val sample = sampleGalleryDetail(SiteId.BAOZIMH)
        val item = sample.item.copy(pageCount = 0, extra = mapOf("chapterRestricted" to "true"))
        val detail = sample.copy(item = item, pageCount = 0, pages = emptyList(), chaptersUrl = null)
        val state = GalleryDetailUiState(item.siteId, item.id, item.url, detail = detail, isOfflineComplete = true)
        var searches = 0
        var offline = false
        val actions = GalleryHeroActions(
            onOpenReader = { _, local -> offline = local }, onRead = { error("No online chapter") },
            onOpenAuthor = {}, onLongPressAuthor = {}, onToggleWatchLater = {}, onToggleFavorite = {},
            onToggleLike = {}, onToggleSeriesFollow = {}, onOpenShelfPicker = {}, onOpenDownloadSheet = {},
            onExportCbz = {}, onFindSameWork = { searches++ },
        )
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { it.setContent { RavenTheme { GalleryReadActions(state, detail, actions) } } }
            compose.onNodeWithTag(ReaderTestTags.GALLERY_DETAIL_PRIMARY_CTA).assertDoesNotExist()
            compose.onNodeWithTag(ReaderTestTags.GALLERY_FIND_ALTERNATIVE).assertIsDisplayed().performClick()
            compose.onNodeWithText("离线读").performClick()
            compose.runOnIdle {
                assertEquals(1, searches)
                assertEquals(true, offline)
            }
        }
    }

    private fun checkActions(siteId: SiteId, url: String) {
        val sample = sampleGalleryDetail(siteId)
        val item = sample.item.copy(url = url)
        val detail = sample.copy(item = item)
        val started = mutableListOf<Intent>()
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val context = object : ContextWrapper(activity) {
                    override fun startActivity(intent: Intent) { started += intent }
                }
                activity.setContent {
                    RavenTheme {
                        CompositionLocalProvider(LocalContext provides context) {
                            GalleryLibraryActions(
                                GalleryDetailUiState(siteId, item.id, url, detail = detail), detail,
                                {}, {}, {}, {}, {}, {}, {}, {}, item,
                            )
                        }
                    }
                }
            }
            compose.onNodeWithText("更多").performClick()
            compose.onNodeWithText("分享").performScrollTo().performClick()
            compose.runOnIdle {
                val chooser = started.single()
                assertEquals(Intent.ACTION_CHOOSER, chooser.action)
                val share = requireNotNull(chooser.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java))
                assertEquals(Intent.ACTION_SEND, share.action)
                assertEquals("text/plain", share.type)
                val expected = if (siteId.isLocal) item.title else "${item.title}\n$url"
                assertEquals(expected, share.getStringExtra(Intent.EXTRA_TEXT))
            }
            compose.onNodeWithText("更多").performClick()
            val browser = compose.onNodeWithText("浏览器打开")
            if (siteId.isLocal) {
                browser.assertDoesNotExist()
            } else {
                browser.performScrollTo().performClick()
                compose.runOnIdle {
                    assertEquals(Intent.ACTION_VIEW, started.last().action)
                    assertEquals(url, started.last().dataString)
                }
            }
        }
    }

    @Test fun fourShortLinesCanExpandAndCollapse() {
        val detail = sampleGalleryDetail().copy(description = "一\n二\n三\n四")
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    RavenTheme {
                        RavenDetailDescription(AnnotatedString(detail.description))
                    }
                }
            }
            compose.onNodeWithText("展开全部").performClick()
            compose.onNodeWithText("收起").performClick()
            compose.onNodeWithText("展开全部").assertIsDisplayed()
        }
    }
}
