package com.raven.app

import android.app.Application
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.raven.app.core.designsystem.theme.RavenTheme
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.feature.player.PlayerLaunchArgs
import kotlin.reflect.typeOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Confirms a shared link by pressing the sheet's primary action and asserts the single resolved
 * destination or host callback that each [ResolvedLink] variant must produce.
 *
 * The sheet is mounted on the first composition frame because a modal sheet created after the
 * first frame is not laid out by the Robolectric window in time to receive injected touch input.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SharedLinkNavigationTest {
    @get:Rule
    val compose = createComposeRule()

    private val launched = mutableListOf<PlayerLaunchArgs>()
    private val readerRoutes = mutableListOf<RavenRoute.Reader>()
    private var dismissed = 0
    private var controller: NavHostController? = null

    private val mediaParentTypeMap = mapOf(typeOf<RavenRoute.ReaderParent?>() to ReaderParentNavType)

    private val hostActions = object : MainActivityHostActions {
        override val fileProviderAuthority: String = "com.raven.app.debug.files"
        override fun launchPlayer(args: PlayerLaunchArgs) { launched += args }
        override suspend fun launchQueuedPlayer(args: PlayerLaunchArgs): Boolean = false
        override suspend fun deliverQueuedMedia(siteId: SiteId, mediaId: String, open: () -> Unit): Boolean = false
        override fun launchWebViewAuth(siteId: SiteId) = Unit
        override fun setSystemBarsVisible(visible: Boolean) = Unit
        override fun setReaderBrightness(value: Float) = Unit
        override fun setKeepScreenOn(enabled: Boolean) = Unit
        override fun registerVolumeKeyHandler(handler: ((Boolean, Boolean) -> Boolean)?) = Unit
        override fun acquireReaderWindowSession(sessionToken: String) =
            throw UnsupportedOperationException("window session covered elsewhere")
        override fun registerReaderKeyboardHandler(handler: (android.view.KeyEvent) -> Boolean): () -> Unit = {}
        override fun shareFiles(uris: List<android.net.Uri>, mimeType: String, subject: String) = Unit
        override fun openAppUpdateInstaller(apkFile: java.io.File) = Unit
    }

    private fun render(prompt: SharedLinkPrompt?) {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            RavenTheme {
                val navController = rememberNavController()
                NavHost(navController = navController, startDestination = RavenRoute.Home) {
                    composable<RavenRoute.Home> {}
                    composable<RavenRoute.AudioWork> {}
                    composable<RavenRoute.GalleryDetail>(typeMap = mediaParentTypeMap) {}
                    composable<RavenRoute.NovelDetail> {}
                    composable<RavenRoute.NovelReader> {}
                    composable<RavenRoute.SiteFeed> {}
                    composable<RavenRoute.SiteDirectory> {}
                }
                SharedLinkNavigation(
                    pendingSharedLink = prompt,
                    onDismissSharedLink = { dismissed++ },
                    navController = navController,
                    hostActions = hostActions,
                    navigateReaderRoute = { readerRoutes += it },
                )
                SideEffect { controller = navController }
            }
        }
        compose.mainClock.advanceTimeByFrame()
        compose.mainClock.advanceTimeBy(600L)
    }

    private fun confirm(link: ResolvedLink) {
        render(SharedLinkPrompt(rawText = "shared", plugin = null, resolved = link))
        compose.onNodeWithTag("shared_link_confirm_button").performClick()
        compose.mainClock.advanceTimeByFrame()
        compose.mainClock.advanceTimeBy(600L)
        assertEquals(1, dismissed)
    }

    @Test
    fun nothingRendersWithoutAPendingSharedLink() {
        render(prompt = null)

        compose.onNodeWithTag("shared_link_sheet").assertDoesNotExist()
        compose.onNodeWithTag("shared_link_confirm_button").assertDoesNotExist()
    }

    @Test
    fun videoLinksLaunchThePlayerInsteadOfNavigating() {
        confirm(ResolvedLink.Video(SiteId.R34V, "9", "https://rule34video.com/video/9/"))

        val args = launched.single()
        assertEquals(SiteId.R34V, args.siteId)
        assertEquals("9", args.mediaId)
        assertEquals("https://rule34video.com/video/9/", args.url)
        assertTrue(readerRoutes.isEmpty())
        assertTrue(requireNotNull(controller?.currentDestination).hasRoute<RavenRoute.Home>())
    }

    @Test
    fun audioLinksOpenTheAudioWorkDestination() {
        confirm(ResolvedLink.Audio(SiteId.ASMR100, "RJ9", "https://asmr.one/work/RJ9"))

        assertEquals(
            RavenRoute.AudioWork(SiteId.ASMR100.value, "RJ9", "https://asmr.one/work/RJ9"),
            requireNotNull(controller?.currentBackStackEntry).toRoute<RavenRoute.AudioWork>(),
        )
    }

    @Test
    fun galleryPagesOpenTheReaderAtTheSharedPage() {
        confirm(ResolvedLink.Gallery(SiteId.NHENTAI, "177013", "https://nhentai.net/g/177013/", pageIndex = 5))

        assertEquals(
            RavenRoute.Reader(SiteId.NHENTAI.value, "177013", "https://nhentai.net/g/177013/", startPage = 5),
            readerRoutes.single(),
        )
    }

    @Test
    fun galleryLinksWithoutAPageOpenTheDetailDestination() {
        confirm(ResolvedLink.Gallery(SiteId.NHENTAI, "177013", "https://nhentai.net/g/177013/"))

        assertEquals(
            RavenRoute.GalleryDetail(SiteId.NHENTAI.value, "177013", "https://nhentai.net/g/177013/"),
            requireNotNull(controller?.currentBackStackEntry).toRoute<RavenRoute.GalleryDetail>(),
        )
        assertTrue(readerRoutes.isEmpty())
    }

    @Test
    fun feedLinksOpenTheMatchingSiteFeedRoute() {
        confirm(ResolvedLink.Feed(FeedRequest(SiteId.R34V, section = "popular")))

        val feed = requireNotNull(controller?.currentBackStackEntry).toRoute<RavenRoute.SiteFeed>()
        assertEquals(SiteId.R34V.value, feed.siteId)
        assertEquals("popular", feed.section)
    }

    @Test
    fun directoryLinksOpenTheSiteDirectory() {
        confirm(ResolvedLink.Directory(SiteId.EHENTAI, "channels", "https://e-hentai.org/channels"))

        assertEquals(
            RavenRoute.SiteDirectory(SiteId.EHENTAI.value, "channels"),
            requireNotNull(controller?.currentBackStackEntry).toRoute<RavenRoute.SiteDirectory>(),
        )
    }

    @Test
    fun novelChaptersOpenTheChapterReader() {
        confirm(
            ResolvedLink.Novel(
                siteId = SiteId.LINOVELIB,
                id = "1",
                canonicalUrl = "https://www.linovelib.com/novel/1.html",
                chapterId = "2",
                chapterUrl = "https://www.linovelib.com/novel/1/2.html",
            ),
        )

        assertEquals(
            RavenRoute.NovelReader(
                siteId = SiteId.LINOVELIB.value,
                mediaId = "1",
                novelUrl = "https://www.linovelib.com/novel/1.html",
                chapterId = "2",
                chapterUrl = "https://www.linovelib.com/novel/1/2.html",
            ),
            requireNotNull(controller?.currentBackStackEntry).toRoute<RavenRoute.NovelReader>(),
        )
    }

    @Test
    fun copynovelVolumeLinksOpenTheChapterReaderWithTheVolumeAddress() {
        confirm(
            ResolvedLink.Novel(
                siteId = SiteId.COPYNOVEL,
                id = "7",
                canonicalUrl = "https://www.mangacopy.com/book/7",
                chapterId = "7",
                chapterUrl = "https://www.mangacopy.com/book/7/volume/7",
            ),
        )

        assertEquals(
            RavenRoute.NovelReader(
                siteId = SiteId.COPYNOVEL.value,
                mediaId = "7",
                novelUrl = "https://www.mangacopy.com/book/7",
                chapterId = "7",
                chapterUrl = "https://www.mangacopy.com/book/7/volume/7",
            ),
            requireNotNull(controller?.currentBackStackEntry).toRoute<RavenRoute.NovelReader>(),
        )
    }

    @Test
    fun novelsWithoutAChapterOpenTheDetailPage() {
        confirm(ResolvedLink.Novel(SiteId.COPYNOVEL, "7", "https://www.mangacopy.com/book/7"))

        assertEquals(
            RavenRoute.NovelDetail(SiteId.COPYNOVEL.value, "7", "https://www.mangacopy.com/book/7"),
            requireNotNull(controller?.currentBackStackEntry).toRoute<RavenRoute.NovelDetail>(),
        )
    }
}
