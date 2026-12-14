package com.raven.app.feature.reader

import android.app.Application
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ActivityScenario
import com.raven.app.core.database.dao.MediaLikeDao
import com.raven.app.core.database.entity.MediaLikeEntity
import com.raven.app.core.database.repository.LikeRepository
import com.raven.app.core.designsystem.theme.RavenTheme
import com.raven.app.core.media.reader.OfflineGallerySnapshot
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.FavoriteKind
import com.raven.app.core.model.FeatureTutorialIds
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w600dp-mdpi")
class GalleryDetailEmbeddedVideosTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())

    @get:Rule
    val compose = createEmptyComposeRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun photoOnlyAndMarkedMissingVideoDetailsRenderNoEmbeddedVideosShelf() {
        val pureHarness = ReaderTestHarness(mainDispatcherRule.dispatcher, tempFolder.newFolder())
        val pureDetail = cosplayDetail(embeddedVideos = emptyList())
        val pureViewModel = createViewModel(pureDetail, pureHarness)
        mainDispatcherRule.dispatcher.scheduler.advanceUntilIdle()
        assertEquals(pureDetail.item.id, pureViewModel.uiState.value.detail?.item?.id)
        val pureNavigator = RecordingNavigator()
        launchGallery(pureViewModel, pureNavigator).use {
            compose.waitForIdle()
            compose.onNodeWithTag(ReaderTestTags.GALLERY_DETAIL_SCREEN).assertIsDisplayed()
            compose.onNodeWithTag(ReaderTestTags.GALLERY_DETAIL_EMBEDDED_VIDEOS).assertDoesNotExist()
            compose.onNodeWithText("内嵌视频").assertDoesNotExist()
            assertTrue(pureNavigator.videos.isEmpty())
        }

        val markedHarness = ReaderTestHarness(mainDispatcherRule.dispatcher, tempFolder.newFolder())
        val markedDetail = cosplayDetail(
            embeddedVideos = emptyList(),
            extra = mapOf("badge" to "含视频"),
        )
        val markedViewModel = createViewModel(markedDetail, markedHarness)
        mainDispatcherRule.dispatcher.scheduler.advanceUntilIdle()
        assertEquals(markedDetail.item.id, markedViewModel.uiState.value.detail?.item?.id)
        val markedNavigator = RecordingNavigator()
        launchGallery(markedViewModel, markedNavigator).use {
            compose.waitForIdle()
            compose.onNodeWithTag(ReaderTestTags.GALLERY_DETAIL_SCREEN).assertIsDisplayed()
            compose.onNodeWithTag(ReaderTestTags.GALLERY_DETAIL_EMBEDDED_VIDEOS).assertDoesNotExist()
            compose.onNodeWithText("内嵌视频").assertDoesNotExist()
            assertTrue(markedNavigator.videos.isEmpty())
        }
    }

    @Test
    fun twoEmbeddedVideosShowCountAndOrderAndSecondCardOpensSecondIdentity() {
        val first = embeddedVideo(FIRST_UUID, 1)
        val second = embeddedVideo(SECOND_UUID, 2)
        val detail = cosplayDetail(embeddedVideos = listOf(first, second))
        val harness = ReaderTestHarness(mainDispatcherRule.dispatcher, tempFolder.newFolder())
        val navigator = RecordingNavigator()
        val viewModel = createViewModel(detail, harness)
        mainDispatcherRule.dispatcher.scheduler.advanceUntilIdle()
        assertEquals(detail.item.id, viewModel.uiState.value.detail?.item?.id)
        launchGallery(viewModel, navigator).use {
            compose.waitForIdle()
            compose.onNode(hasVerticalScroll())
                .performScrollToNode(hasTestTag(ReaderTestTags.GALLERY_DETAIL_EMBEDDED_VIDEOS))
            compose.onNodeWithTag(ReaderTestTags.GALLERY_DETAIL_EMBEDDED_VIDEOS).assertIsDisplayed()
            compose.onNodeWithText("2 个可播放视频").assertIsDisplayed()
            val firstNode = compose.onNodeWithTag("raven_video_card_${first.id}").assertIsDisplayed()
            val secondNode = compose.onNodeWithTag("raven_video_card_${second.id}").assertIsDisplayed()
            val firstBounds = firstNode.fetchSemanticsNode().boundsInRoot
            val secondBounds = secondNode.fetchSemanticsNode().boundsInRoot
            assertTrue("first video card must precede the second", firstBounds.left < secondBounds.left)

            secondNode.performClick()
            compose.waitForIdle()
            val opened = navigator.videos.single()
            assertEquals(SiteId.COSPLAYTELE, opened.siteId)
            assertEquals(second.id, opened.mediaId)
            assertEquals(second.url, opened.url)
            assertEquals("文章内视频 2", opened.title)
            assertEquals(second.coverUrl, opened.coverUrl)
        }
    }

    @Test
    fun returningFromSecondVideoRestoresOriginalPositionAndKeepsSingleFavoriteAndLike() {
        val first = embeddedVideo(FIRST_UUID, 1)
        val second = embeddedVideo(SECOND_UUID, 2)
        val detail = cosplayDetail(embeddedVideos = listOf(first, second), pageCount = 12)
        val harness = ReaderTestHarness(mainDispatcherRule.dispatcher, tempFolder.newFolder())
        val likeRepository = LikeRepository(InMemoryMediaLikeDao(), harness.transactionRunner, harness.clock)
        val activePlayer = mutableStateOf<VideoCall?>(null)
        val navigator = RecordingNavigator { call -> activePlayer.value = call }
        val viewModel = createViewModel(detail, harness, likeRepository)
        mainDispatcherRule.dispatcher.scheduler.advanceUntilIdle()
        assertEquals(detail.item.id, viewModel.uiState.value.detail?.item?.id)
        launchGallery(viewModel, navigator, activePlayer).use {
            compose.waitForIdle()
            compose.onNodeWithText("收藏").performClick()
            compose.onNodeWithTag("gallery_action_like").performClick()
            compose.waitForIdle()
            mainDispatcherRule.dispatcher.scheduler.advanceUntilIdle()
            assertEquals(1, favoriteRows(harness).size)
            assertEquals(FavoriteKind.PHOTO, favoriteRows(harness).single().kind)
            assertEquals(detail.item.id, favoriteRows(harness).single().targetId)
            assertEquals(1, likeRows(likeRepository).size)
            assertEquals(detail.item.id, likeRows(likeRepository).single().mediaId)
            assertTrue(viewModel.uiState.value.isFavorite)
            assertTrue(viewModel.uiState.value.isLiked)

            compose.onNode(hasVerticalScroll())
                .performScrollToNode(hasTestTag(ReaderTestTags.GALLERY_DETAIL_EMBEDDED_VIDEOS))
            compose.onNodeWithTag(ReaderTestTags.GALLERY_DETAIL_EMBEDDED_VIDEOS).assertIsDisplayed()
            val card = compose.onNodeWithTag("raven_video_card_${second.id}").assertIsDisplayed()
            val before = card.fetchSemanticsNode().boundsInRoot
            card.performClick()
            compose.waitForIdle()
            assertEquals(second.id, navigator.videos.single().mediaId)
            compose.onNodeWithTag(PLAYER_OVERLAY_TAG).assertIsDisplayed()

            compose.onNodeWithText("返回原图").performClick()
            compose.waitForIdle()
            compose.onNodeWithTag(PLAYER_OVERLAY_TAG).assertDoesNotExist()
            val after = compose.onNodeWithTag("raven_video_card_${second.id}").assertIsDisplayed()
                .fetchSemanticsNode().boundsInRoot
            assertEquals(before.left, after.left, 0.5f)
            assertEquals(before.top, after.top, 0.5f)

            compose.runOnIdle {
                assertEquals(1, favoriteRows(harness).size)
                assertEquals(FavoriteKind.PHOTO, favoriteRows(harness).single().kind)
                assertEquals(detail.item.id, favoriteRows(harness).single().targetId)
                assertEquals(1, likeRows(likeRepository).size)
                assertEquals(detail.item.id, likeRows(likeRepository).single().mediaId)
                assertTrue(viewModel.uiState.value.isFavorite)
                assertTrue(viewModel.uiState.value.isLiked)
            }
        }
    }

    private fun hasVerticalScroll() = hasScrollAction() and
        SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)

    private fun favoriteRows(harness: ReaderTestHarness) =
        runBlocking { harness.favoriteRepository.observeAll().first() }

    private fun likeRows(repository: LikeRepository) =
        runBlocking { repository.getAll() }

    private fun createViewModel(
        detail: GalleryDetail,
        harness: ReaderTestHarness,
        likeRepository: LikeRepository? = null,
    ): GalleryDetailViewModel {
        runBlocking { harness.preferencesRepository.tutorials.markTutorialSeen(FeatureTutorialIds.DETAIL_ACTIONS) }
        val siteId = detail.item.siteId
        val registry = SiteRegistry(
            listOf(
                FakeGallerySitePlugin(
                    sampleSiteDescriptor(
                        siteId,
                        primaryKind = MediaKind.PHOTO,
                        capabilities = setOf(SiteCapability.DUAL_MEDIA, SiteCapability.TAGS),
                    ),
                    detailHandler = { detail },
                ),
            ),
        )
        val loader = FakeReaderPageLoader(
            detailLoader = { _, _, _, _ -> OfflineGallerySnapshot(detail, emptyList(), emptyList(), "", false) },
        )
        return GalleryDetailViewModel(
            route = RavenRoute.GalleryDetail(siteId.value, detail.item.id, detail.item.url),
            dependencies = GalleryDetailViewModelDependencies(
                siteRegistry = registry,
                pageLoader = loader,
                localLibraryImporter = harness.localLibraryImporter,
                downloadGateway = FakeGalleryDownloadGateway(),
                exportGateway = harness.exportGateway,
                historyRepository = harness.historyRepository,
                favoriteRepository = harness.favoriteRepository,
                shelfRepository = harness.shelfRepository,
                bookmarkRepository = harness.bookmarkRepository,
                subscriptionRepository = harness.subscriptionRepository,
                preferencesRepository = harness.preferencesRepository,
                dispatchers = harness.dispatchers,
            ),
            options = GalleryDetailViewModelOptions(
                clock = harness.clock,
                likeRepository = likeRepository,
            ),
        )
    }

    private fun launchGallery(
        viewModel: GalleryDetailViewModel,
        navigator: ReaderNavigator,
        activePlayer: MutableState<VideoCall?>? = null,
    ): ActivityScenario<ComponentActivity> =
        ActivityScenario.launch(ComponentActivity::class.java).also { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    RavenTheme {
                        Box(modifier = Modifier.fillMaxSize()) {
                            GalleryDetailScreen(viewModel = viewModel, navigator = navigator)
                            activePlayer?.let { playerState ->
                                val call = playerState.value
                                if (call != null) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .background(Color.Black)
                                            .testTag(PLAYER_OVERLAY_TAG),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.Center,
                                    ) {
                                        Text("播放中 ${call.mediaId}")
                                        Button(onClick = { playerState.value = null }) {
                                            Text("返回原图")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

    private fun cosplayDetail(
        embeddedVideos: List<MediaItem>,
        pageCount: Int = 10,
        extra: Map<String, String> = emptyMap(),
    ): GalleryDetail {
        val base = sampleGalleryDetail(
            siteId = SiteId.COSPLAYTELE,
            mediaId = "g05-two-clips",
            pageCount = pageCount,
            kind = MediaKind.PHOTO,
            embeddedVideos = embeddedVideos,
        )
        val item = base.item.copy(
            url = ARTICLE_URL,
            title = "Cosplaytele G05 图集",
            extra = extra,
        )
        val pages = base.pages.map { page ->
            page.copy(
                pageUrl = "${ARTICLE_URL}#${page.index}-1-0",
                imageUrl = "https://cosplaytele.com/wp-content/uploads/2026/11/g05-${page.index}.webp",
                thumbUrl = null,
            )
        }
        return base.copy(item = item, pages = pages, description = "G05 图集简介")
    }

    private fun embeddedVideo(uuid: String, index: Int) = MediaItem(
        siteId = SiteId.COSPLAYTELE,
        id = "video-$uuid",
        url = "$ARTICLE_URL#video-$uuid",
        kind = MediaKind.VIDEO,
        title = "文章内视频 $index",
        coverUrl = "https://cosplaytele.com/wp-content/uploads/2026/11/g05-1.webp",
    )

    private data class VideoCall(
        val siteId: SiteId,
        val mediaId: String,
        val url: String,
        val title: String,
        val coverUrl: String,
    )

    private class RecordingNavigator(
        private val onVideo: (VideoCall) -> Unit = {},
    ) : ReaderNavigator {
        val videos = mutableListOf<VideoCall>()

        override fun openReader(
            siteId: SiteId,
            mediaId: String,
            url: String,
            startPage: Int,
            offlineOnly: Boolean,
            queueToken: String?,
            parent: RavenRoute.ReaderParent?,
        ) = Unit

        override fun openVideo(
            siteId: SiteId,
            mediaId: String,
            url: String,
            title: String,
            coverUrl: String,
        ) {
            val call = VideoCall(siteId, mediaId, url, title, coverUrl)
            videos += call
            onVideo(call)
        }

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

    private class InMemoryMediaLikeDao : MediaLikeDao {
        private val rows = MutableStateFlow<List<MediaLikeEntity>>(emptyList())

        override fun observeAll(): Flow<List<MediaLikeEntity>> = rows
        override fun observeBySite(siteId: String): Flow<List<MediaLikeEntity>> =
            rows.map { list -> list.filter { it.siteId == siteId } }
        override fun observeExists(siteId: String, mediaId: String): Flow<Boolean> =
            rows.map { list -> list.any { it.siteId == siteId && it.mediaId == mediaId } }
        override suspend fun exists(siteId: String, mediaId: String): Boolean =
            rows.value.any { it.siteId == siteId && it.mediaId == mediaId }
        override suspend fun getAll(): List<MediaLikeEntity> = rows.value
        override suspend fun upsert(entity: MediaLikeEntity) {
            rows.update { list ->
                list.filterNot { it.siteId == entity.siteId && it.mediaId == entity.mediaId } + entity
            }
        }
        override suspend fun upsertAll(entities: List<MediaLikeEntity>) = entities.forEach { upsert(it) }
        override suspend fun delete(siteId: String, mediaId: String) {
            rows.update { list -> list.filterNot { it.siteId == siteId && it.mediaId == mediaId } }
        }
        override suspend fun deleteBySite(siteId: String) {
            rows.update { list -> list.filterNot { it.siteId == siteId } }
        }
        override suspend fun deleteAll() {
            rows.value = emptyList()
        }
    }

    private companion object {
        const val ARTICLE_URL = "https://cosplaytele.com/g05-two-clips/"
        const val FIRST_UUID = "11111111-2222-4333-8444-555555555555"
        const val SECOND_UUID = "66666666-7777-4888-8999-aaaaaaaaaaaa"
        const val PLAYER_OVERLAY_TAG = "fake_player_overlay"
    }
}
