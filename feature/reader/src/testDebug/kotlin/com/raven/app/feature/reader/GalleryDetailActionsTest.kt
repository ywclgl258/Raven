package com.raven.app.feature.reader

import android.app.Application
import android.content.ContextWrapper
import android.content.Intent
import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.AnnotatedString
import androidx.test.core.app.ActivityScenario
import com.raven.app.core.designsystem.component.LocalRavenImageRequestDecorator
import com.raven.app.core.designsystem.component.RavenDetailDescription
import com.raven.app.core.designsystem.theme.RavenTheme
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.CompletableDeferred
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

    @Test fun pageLinkOnlyResolvesReaderThumbnail() = checkPreview(null, offline = false, safe = false)

    @Test fun offlineThumbnailBypassesRemoteLink() = checkPreview(
        GalleryPage(2, "page", thumbUrl = "https://example.org/remote.jpg"), offline = true, safe = false,
    )

    @Test fun safeCoverDoesNotLoadReaderThumbnail() = checkPreview(null, offline = false, safe = true)

    @Test fun failedThumbnailFallsBackToReader() = checkPreview(
        GalleryPage(2, "page", thumbUrl = "file:///missing-thumb.jpg"), offline = false, safe = false,
    )

    @Test fun changingPreviewPageClearsThePreviousBitmapBeforeLoading() {
        val page = mutableStateOf(2)
        val pending = CompletableDeferred<Unit>()
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    RavenTheme {
                        PreviewPageTile(
                            SiteId.EHENTAI, page.value, null, offlineOnly = false,
                            loadPreview = {
                                if (it == 3) pending.await()
                                Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
                            },
                            isCurrentPage = false, isBookmarked = false, onClick = {},
                        )
                    }
                }
            }
            compose.onNodeWithContentDescription("第 2 页", useUnmergedTree = true).assertIsDisplayed()
            compose.runOnIdle { page.value = 3 }
            compose.onNodeWithText("P3", useUnmergedTree = true).assertIsDisplayed()
            compose.onNodeWithContentDescription("第 3 页", useUnmergedTree = true).assertDoesNotExist()
            compose.runOnIdle { pending.complete(Unit) }
            compose.onNodeWithContentDescription("第 3 页", useUnmergedTree = true).assertIsDisplayed()
        }
    }

    private fun checkPreview(page: GalleryPage?, offline: Boolean, safe: Boolean) {
        val calls = mutableListOf<Int>()
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    CompositionLocalProvider(LocalRavenImageRequestDecorator provides { builder, _ -> builder.data(null) }) {
                        RavenTheme(safeCoverMode = safe) {
                            PreviewPageTile(
                                SiteId.EHENTAI, 2, page, offline,
                                loadPreview = {
                                    calls += it
                                    Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
                                },
                                isCurrentPage = false, isBookmarked = false, onClick = {},
                            )
                        }
                    }
                }
            }
            compose.waitForIdle()
            if (safe) {
                assertEquals(emptyList<Int>(), calls)
            } else {
                compose.waitUntil(5_000) { calls.isNotEmpty() }
                compose.onNodeWithContentDescription("第 2 页", useUnmergedTree = true).assertIsDisplayed()
                assertEquals(listOf(2), calls)
            }
        }
    }

    @Test fun completedDownloadRequiresExplicitConfirmation() {
        val item = DownloadItem(
            "id", SiteId.EHENTAI, "one", "", "测试作品", kind = DownloadKind.COMIC,
            status = DownloadStatus.COMPLETED, pinnedKeep = true,
        )
        val removed = mutableListOf<DownloadItem>()
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    RavenTheme {
                        SelectiveDownloadBottomSheet(
                            3, null, DownloadSheetState(), item, { removed += it }, false, null,
                            onDismiss = {}, onSelectAll = {}, onPreferOriginal = {}, onRangeChange = {}, onConfirm = {},
                        )
                    }
                }
            }
            compose.onNodeWithText("删除离线下载").performClick()
            compose.onNodeWithText("测试作品", substring = true).assertIsDisplayed()
            compose.onNodeWithText("取消").performClick()
            assertEquals(emptyList<DownloadItem>(), removed)
            compose.onNodeWithText("删除离线下载").performClick()
            compose.onNodeWithText("确认删除").performClick()
            assertEquals(listOf(item), removed)
        }
    }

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
