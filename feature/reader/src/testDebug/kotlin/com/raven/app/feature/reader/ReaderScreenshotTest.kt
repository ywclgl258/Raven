package com.raven.app.feature.reader

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.lifecycle.viewModelScope
import com.raven.app.core.designsystem.component.LocalRavenImageRequestDecorator
import com.raven.app.core.media.reader.OfflineGallerySnapshot
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.FeatureTutorialIds
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.testing.screenshot.RavenScreenshotTest
import com.raven.app.testing.screenshot.ScreenshotViewport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Rule
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class ReaderScreenshotTest : RavenScreenshotTest() {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())

    @get:Rule
    val tempFolder = TemporaryFolder()

    override fun render(viewport: ScreenshotViewport) {
        val harness = ReaderTestHarness(mainDispatcherRule.dispatcher, tempFolder.newFolder())
        runBlocking { harness.preferencesRepository.tutorials.markTutorialSeen(FeatureTutorialIds.READER_SERIAL) }
        val siteId = SiteId("screenshot-library")
        val detail = sampleGalleryDetail(siteId, mediaId = "night-train", pageCount = 4)
        val registry = SiteRegistry(
            listOf(FakeGallerySitePlugin(sampleSiteDescriptor(siteId, displayName = "Raven Comics"), detailHandler = { detail })),
        )
        val loader = FakeReaderPageLoader(
            detailLoader = { _, _, _, _ -> OfflineGallerySnapshot(detail, emptyList(), emptyList(), "", false) },
            pageHandler = { gallery, pageIndex, _, _ ->
                val bitmap = drawSamplePage(pageIndex)
                LoadedReaderPage(
                    page = gallery.pages.first { it.index == pageIndex },
                    bitmap = bitmap,
                    pixelWidth = bitmap.width,
                    pixelHeight = bitmap.height,
                    byteSize = bitmap.byteCount.toLong(),
                    fromCache = true,
                )
            },
        )
        val persistenceScope = CoroutineScope(SupervisorJob() + mainDispatcherRule.dispatcher)
        val viewModel = ReaderViewModel(
            route = RavenRoute.Reader(siteId.value, detail.item.id, detail.item.url, startPage = 1),
            dependencies = ReaderViewModelDependencies(
                siteRegistry = registry,
                pageLoader = loader,
                exportGateway = harness.exportGateway,
                historyRepository = harness.historyRepository,
                bookmarkRepository = harness.bookmarkRepository,
                preferencesRepository = harness.preferencesRepository,
                shelfRepository = harness.shelfRepository,
                playbackQueueStore = harness.playbackQueueStore,
                dispatchers = harness.dispatchers,
            ),
            bindings = ReaderViewModelBindings(
                persistenceScope = persistenceScope,
                clock = harness.clock,
            ),
        )
        try {
            mainDispatcherRule.dispatcher.scheduler.advanceUntilIdle()
            capture("reader", viewport, ReaderTestTags.READER_BOTTOM_BAR, {
                compose.onNodeWithTag(ReaderTestTags.READER_TOP_BAR, useUnmergedTree = true).assertIsDisplayed()
                compose.onNodeWithContentDescription("第 1 页", useUnmergedTree = true).assertIsDisplayed()
            }) {
                ReaderScreen(viewModel, ScreenshotReaderNavigator)
            }
        } finally {
            viewModel.viewModelScope.cancel()
            persistenceScope.cancel()
        }
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class GalleryDetailScreenshotTest : RavenScreenshotTest() {
    @get:Rule val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())
    @get:Rule val tempFolder = TemporaryFolder()

    override fun render(viewport: ScreenshotViewport) {
        val harness = ReaderTestHarness(mainDispatcherRule.dispatcher, tempFolder.newFolder())
        val sample = sampleGalleryDetail(SiteId("screenshot-library"), mediaId = "night-train", pageCount = 3)
        val art = sample.pages.associate { it.thumbUrl to drawSamplePage(it.index) }
        val cover = drawSamplePage(6)
        val detail = sample.copy(
            item = sample.item.copy(title = "夜行列车 · 春日特别篇", author = AuthorRef("aoki", "青木")),
            description = "在最后一班列车沿着海岸驶离时，车厢里只剩下一封没有寄出的信。",
        )
        val viewModel = galleryTestViewModel(detail, harness)
        try {
            mainDispatcherRule.dispatcher.scheduler.advanceUntilIdle()
            capture("gallery-detail", viewport, ReaderTestTags.GALLERY_DETAIL_PRIMARY_CTA, {
                compose.onNodeWithTag("gallery_open_position").assertIsDisplayed()
                val loaded = compose.onAllNodesWithTag("raven_image_ready", useUnmergedTree = true)
                // Only the cover and previews actually inside this viewport must finish decoding.
                val visible = 1 + sample.pages.count { page ->
                    compose.onNodeWithContentDescription("第 ${page.index} 页", useUnmergedTree = true).isDisplayed()
                }
                compose.waitUntil(5_000) { loaded.fetchSemanticsNodes().size >= visible }
            }) {
                CompositionLocalProvider(
                    LocalRavenImageRequestDecorator provides { builder, _ ->
                        builder.data(art[builder.build().data.toString()] ?: cover)
                    },
                ) {
                    GalleryDetailScreen(viewModel, ScreenshotReaderNavigator)
                }
            }
        } finally {
            viewModel.viewModelScope.cancel()
        }
    }
}

private fun drawSamplePage(pageIndex: Int): Bitmap {
    val bitmap = Bitmap.createBitmap(400, 560, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    canvas.drawColor(Color.rgb(238, 230, 207))
    repeat(3) { panel ->
        val top = 18f + panel * 180f
        paint.color = Color.rgb(28 + pageIndex * 10, 56 + panel * 18, 75 + panel * 12)
        canvas.drawRect(18f, top, 382f, top + 164f, paint)
        paint.color = Color.rgb(248, 206, 127)
        canvas.drawCircle(244f - panel * 45f, top + 45f, 25f, paint)
        paint.color = Color.rgb(134, 157, 170)
        canvas.drawRect(34f, top + 115f, 366f, top + 143f, paint)
        paint.color = Color.rgb(48, 61, 79)
        canvas.drawRect(98f + panel * 33f, top + 90f, 254f + panel * 33f, top + 127f, paint)
    }
    return bitmap
}

private object ScreenshotReaderNavigator : ReaderNavigator {
    override fun openAudioWork(siteId: SiteId, mediaId: String, url: String, title: String, coverUrl: String) = Unit

    override fun openReader(
        siteId: SiteId,
        mediaId: String,
        url: String,
        startPage: Int,
        offlineOnly: Boolean,
        queueToken: String?,
        parent: RavenRoute.ReaderParent?,
    ) = Unit

    override fun openVideo(siteId: SiteId, mediaId: String, url: String, title: String, coverUrl: String) = Unit
    override fun openTagFeed(siteId: SiteId, tag: TagRef) = Unit
    override fun openAuthorFeed(siteId: SiteId, author: AuthorRef) = Unit
    override fun openTagSearch(tag: TagRef, crossSite: Boolean, sourceSiteId: SiteId?) = Unit
    override fun openAuthorSearch(author: AuthorRef, crossSite: Boolean, sourceSiteId: SiteId?) = Unit
    override fun openSiteAccount(siteId: SiteId) = Unit
    override fun setSystemBarsVisible(visible: Boolean) = Unit
    override fun setReaderBrightness(value: Float) = Unit
    override fun setKeepScreenOn(enabled: Boolean) = Unit
    override fun shareFiles(uris: List<Uri>, mimeType: String, subject: String) = Unit
    override fun navigateBack() = Unit
}
