package com.raven.app

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.raven.app.core.designsystem.theme.RavenTheme
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.SiteSessionStore
import com.raven.app.feature.browse.BrowseNavigator
import com.raven.app.feature.library.LibraryNavigator
import com.raven.app.feature.player.PlayerLaunchArgs
import com.raven.app.feature.reader.ReaderNavigator
import com.raven.app.feature.reader.ReaderWindowSession
import com.raven.app.sites.audio.audioSitesModule
import com.raven.app.sites.comic.comicSitesModule
import com.raven.app.sites.gallery.gallerySitesModule
import com.raven.app.sites.novel.novelSitesModule
import com.raven.app.sites.video.videoSitesModule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.reflect.typeOf

/**
 * Binds the browse / library / reader navigators to a real [NavHostController] and asserts the
 * exact destination and arguments each contract method pushes, including the host callbacks that
 * must never touch the navigation stack.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class RavenNavigatorTest {
    @get:Rule
    val compose = createComposeRule()

    private val launched = mutableListOf<PlayerLaunchArgs>()
    private val searches = mutableListOf<RavenRoute.Search>()
    private val readerRoutes = mutableListOf<RavenRoute.Reader>()
    private val sharedFiles = mutableListOf<String>()
    private var safeCoverToggles = 0
    private var brightness = Float.NaN
    private var controller: NavHostController? = null
    private var browse: BrowseNavigator? = null
    private var library: LibraryNavigator? = null
    private var reader: ReaderNavigator? = null

    private val hostActions = object : MainActivityHostActions {
        override val fileProviderAuthority: String = "com.raven.app.debug.files"
        override fun launchPlayer(args: PlayerLaunchArgs) { launched += args }
        override suspend fun launchQueuedPlayer(args: PlayerLaunchArgs): Boolean {
            launched += args
            return true
        }
        override suspend fun deliverQueuedMedia(siteId: SiteId, mediaId: String, open: () -> Unit): Boolean {
            open()
            return true
        }
        override fun launchWebViewAuth(siteId: SiteId) = Unit
        override fun setSystemBarsVisible(visible: Boolean) = Unit
        override fun setReaderBrightness(value: Float) { brightness = value }
        override fun setKeepScreenOn(enabled: Boolean) = Unit
        override fun registerVolumeKeyHandler(handler: ((Boolean, Boolean) -> Boolean)?) = Unit
        override fun acquireReaderWindowSession(sessionToken: String): ReaderWindowSession =
            throw UnsupportedOperationException("window session is covered by ReaderWindowHostController tests")
        override fun registerReaderKeyboardHandler(handler: (android.view.KeyEvent) -> Boolean): () -> Unit = {}
        override fun shareFiles(uris: List<Uri>, mimeType: String, subject: String) { sharedFiles += subject }
        override fun openAppUpdateInstaller(apkFile: java.io.File) = Unit
    }

    private val safeCoverState = mutableStateOf<(() -> Unit)?>({ safeCoverToggles++ })

    private val mediaParentTypeMap = mapOf(typeOf<RavenRoute.ReaderParent?>() to ReaderParentNavType)

    @Before
    fun setUp() {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            RavenTheme {
                val navController = rememberNavController()
                NavHost(navController = navController, startDestination = RavenRoute.Home) {
                    composable<RavenRoute.Home> {}
                    composable<RavenRoute.GalleryDetail>(typeMap = mediaParentTypeMap) {}
                    composable<RavenRoute.Reader>(typeMap = mediaParentTypeMap) {}
                    composable<RavenRoute.AudioWork> {}
                    composable<RavenRoute.NovelDetail> {}
                    composable<RavenRoute.NovelReader> {}
                    composable<RavenRoute.VideoDetail> {}
                    composable<RavenRoute.SiteFeed> {}
                    composable<RavenRoute.SiteDirectory> {}
                    composable<RavenRoute.SiteFunctions> {}
                    composable<RavenRoute.SiteAccount> {}
                    composable<RavenRoute.ShelfDetail> {}
                    composable<RavenRoute.SmartShelfDetail> {}
                    composable<RavenRoute.Downloads> {}
                    composable<RavenRoute.Favorites> {}
                    composable<RavenRoute.Subscriptions> {}
                    composable<RavenRoute.History> {}
                    composable<RavenRoute.Settings> {}
                    composable<RavenRoute.Search> {}
                    composable<RavenRoute.GlobalInbox> {}
                    composable<RavenRoute.LocalLibrary> {}
                    composable<RavenRoute.TagDictionary> {}
                    composable<RavenRoute.StorageHealth> {}
                    composable<RavenRoute.LanSync> {}
                    composable<RavenRoute.BackupRestore> {}
                }
                val browseNavigator = rememberRavenBrowseNavigator(
                    navController = navController,
                    hostActions = hostActions,
                    openSearchRoute = { searches += it },
                    navigateReaderRoute = { readerRoutes += it },
                    onToggleSafeCoverMode = safeCoverState,
                )
                val libraryNavigator = rememberRavenLibraryNavigator(
                    navController = navController,
                    hostActions = hostActions,
                    openSearchRoute = { searches += it },
                    navigateReaderRoute = { readerRoutes += it },
                )
                SideEffect {
                    controller = navController
                    browse = browseNavigator
                    library = libraryNavigator
                }
            }
        }
        compose.mainClock.advanceTimeByFrame()
        compose.mainClock.advanceTimeBy(200L)
    }

    private fun runOnUi(block: () -> Unit) {
        compose.runOnUiThread { block() }
        compose.mainClock.advanceTimeByFrame()
        compose.mainClock.advanceTimeBy(200L)
    }

    private inline fun <reified T : RavenRoute> assertDestination(expected: T) {
        val entry = requireNotNull(controller?.currentBackStackEntry) { "no back stack entry" }
        assertTrue("unexpected destination ${entry.destination.route}", entry.destination.hasRoute<T>())
        assertEquals(expected, entry.toRoute<T>())
    }

    private fun api(): LibraryNavigator = requireNotNull(library)

    @Test
    fun libraryNavigatorPushesEveryDetailDestinationWithItsArguments() {
        runOnUi { api().openGallery(SiteId.NHENTAI, "1", "https://nhentai.net/g/1/") }
        assertDestination(RavenRoute.GalleryDetail(SiteId.NHENTAI.value, "1", "https://nhentai.net/g/1/"))

        runOnUi { api().openNovel(SiteId.LINOVELIB, "2", "https://linovelib.com/novel/2.html", "作品", "cover") }
        assertDestination(
            RavenRoute.NovelDetail(SiteId.LINOVELIB.value, "2", "https://linovelib.com/novel/2.html", "作品", "cover"),
        )

        runOnUi { api().openAudioWork(SiteId.ASMR100, "RJ1", "https://asmr.one/work/RJ1", "音声", "cover", "token") }
        val audio = requireNotNull(controller?.currentBackStackEntry).toRoute<RavenRoute.AudioWork>()
        assertEquals("RJ1", audio.mediaId)
        assertEquals("token", audio.queueToken)
        assertEquals("音声", audio.title)

        runOnUi { api().openShelfDetail("watch-later") }
        assertDestination(RavenRoute.ShelfDetail("watch-later"))

        runOnUi { api().openSmartShelfDetail("unfinished") }
        assertDestination(RavenRoute.SmartShelfDetail("unfinished"))
    }

    @Test
    fun libraryNavigatorPushesFeedsSettingsAndAccountRoutes() {
        runOnUi { api().openSiteFeed(RavenRoute.SiteFeed(SiteId.R34V.value, section = "popular")) }
        assertDestination(RavenRoute.SiteFeed(SiteId.R34V.value, section = "popular"))

        runOnUi { api().openSiteDirectory(SiteId.EHENTAI, "channels") }
        assertDestination(RavenRoute.SiteDirectory(SiteId.EHENTAI.value, "channels"))

        runOnUi { api().openSiteFunctions(SiteId.IWARA) }
        assertDestination(RavenRoute.SiteFunctions(SiteId.IWARA.value))

        runOnUi { api().openSiteAccount(SiteId.EXHENTAI) }
        assertDestination(RavenRoute.SiteAccount(SiteId.EXHENTAI.value))

        runOnUi { api().openSiteAccounts() }
        assertDestination(RavenRoute.Settings(section = "accounts"))

        runOnUi { api().openTagDictionary() }
        assertDestination(RavenRoute.TagDictionary)

        runOnUi { api().openStorageHealth() }
        assertDestination(RavenRoute.StorageHealth)

        runOnUi { api().openLanSync() }
        assertDestination(RavenRoute.LanSync)

        runOnUi { api().openBackupRestore() }
        assertDestination(RavenRoute.BackupRestore())

        runOnUi { api().openGlobalInbox() }
        assertDestination(RavenRoute.GlobalInbox)

        runOnUi { api().openLocalLibrary() }
        assertDestination(RavenRoute.LocalLibrary)
    }

    @Test
    fun novelResumeRoutesAndDirectoryNoticeAreForwarded() {
        runOnUi {
            api().openNovelReader(
                SiteId.COPYNOVEL,
                mediaId = "overlord",
                novelUrl = "https://example.test/book/overlord",
                chapterId = "ch2",
                chapterUrl = "https://example.test/book/overlord/chapter/2",
                novelTitle = "不死者之王",
                coverUrl = "cover",
            )
        }
        assertDestination(
            RavenRoute.NovelReader(
                SiteId.COPYNOVEL.value,
                "overlord",
                "https://example.test/book/overlord",
                "ch2",
                "https://example.test/book/overlord/chapter/2",
                "不死者之王",
                "cover",
            ),
        )

        runOnUi {
            api().openNovel(
                SiteId.COPYNOVEL,
                "overlord",
                "https://example.test/book/overlord",
                title = "不死者之王",
                coverUrl = "cover",
                notice = "章节记录不完整，已返回目录，请重新选择章节",
            )
        }
        assertDestination(
            RavenRoute.NovelDetail(
                SiteId.COPYNOVEL.value,
                "overlord",
                "https://example.test/book/overlord",
                "不死者之王",
                "cover",
                notice = "章节记录不完整，已返回目录，请重新选择章节",
            ),
        )

        val browseApi = requireNotNull(browse)
        runOnUi {
            browseApi.openNovelReader(
                SiteId.COPYNOVEL,
                mediaId = "overlord",
                novelUrl = "https://example.test/book/overlord",
                chapterId = "ch2",
                chapterUrl = "https://example.test/book/overlord/chapter/2",
                novelTitle = "不死者之王",
                coverUrl = "cover",
            )
        }
        assertDestination(
            RavenRoute.NovelReader(
                SiteId.COPYNOVEL.value,
                "overlord",
                "https://example.test/book/overlord",
                "ch2",
                "https://example.test/book/overlord/chapter/2",
                "不死者之王",
                "cover",
            ),
        )
        runOnUi {
            browseApi.openNovel(
                SiteId.COPYNOVEL,
                "overlord",
                "https://example.test/book/overlord",
                title = "不死者之王",
                coverUrl = "cover",
                notice = "章节记录不完整，已返回目录，请重新选择章节",
            )
        }
        assertDestination(
            RavenRoute.NovelDetail(
                SiteId.COPYNOVEL.value,
                "overlord",
                "https://example.test/book/overlord",
                "不死者之王",
                "cover",
                notice = "章节记录不完整，已返回目录，请重新选择章节",
            ),
        )
    }

    @Test
    fun libraryNavigatorRoutesSearchAndReaderThroughTheHostCallbacks() {
        val before = controller?.currentBackStackEntry?.id

        runOnUi { api().openSearch(initialQuery = "mecha", crossSite = true, sourceSiteId = SiteId.R34V) }
        runOnUi { api().openSavedSearch("saved-1") }
        runOnUi { api().openReader(SiteId.NHENTAI, "1", "https://nhentai.net/g/1/", startPage = 4) }

        assertEquals(2, searches.size)
        assertEquals(RavenRoute.Search("mecha", true, SiteId.R34V.value), searches[0])
        assertEquals(RavenRoute.Search(savedSearchId = "saved-1"), searches[1])
        assertEquals(
            RavenRoute.Reader(SiteId.NHENTAI.value, "1", "https://nhentai.net/g/1/", startPage = 4),
            readerRoutes.single(),
        )
        assertEquals(before, controller?.currentBackStackEntry?.id)
    }

    @Test
    fun libraryNavigatorRoutesVideoThroughThePlayerHostAndBackPops() {
        runOnUi { api().openSiteFeed(RavenRoute.SiteFeed(SiteId.R34V.value)) }
        runOnUi { api().openVideo(SiteId.R34V, "42", "https://rule34video.com/video/42/", "标题", "cover", offlineOnly = true) }

        assertEquals(1, launched.size)
        val args = launched.single()
        assertEquals(SiteId.R34V, args.siteId)
        assertEquals("42", args.mediaId)
        assertTrue(args.offlineOnly)

        runOnUi { api().navigateBack() }
        assertDestination(RavenRoute.Home)
    }

    @Test
    fun browseNavigatorPushesBrowseDestinations() {
        val browseApi = requireNotNull(browse)

        runOnUi { browseApi.openGallery(SiteId.NHENTAI, "1", "https://nhentai.net/g/1/") }
        assertDestination(RavenRoute.GalleryDetail(SiteId.NHENTAI.value, "1", "https://nhentai.net/g/1/"))

        runOnUi { browseApi.openSiteDirectory(SiteId.GALLERYEPIC, "series:108") }
        assertDestination(RavenRoute.SiteDirectory(SiteId.GALLERYEPIC.value, "series:108"))

        runOnUi { browseApi.openSiteFunctions(SiteId.R34V) }
        assertDestination(RavenRoute.SiteFunctions(SiteId.R34V.value))

        runOnUi { browseApi.openSiteAccount(SiteId.R34V) }
        assertDestination(RavenRoute.SiteAccount(SiteId.R34V.value))

        runOnUi { browseApi.openHistory() }
        assertDestination(RavenRoute.History)

        runOnUi { browseApi.openSubscriptions(SiteId.IWARA) }
        assertDestination(RavenRoute.Subscriptions(SiteId.IWARA.value))

        runOnUi { browseApi.openSettings() }
        assertDestination(RavenRoute.Settings())

        runOnUi { browseApi.openNetworkDiagnostics(SiteId.R34V) }
        assertDestination(RavenRoute.Settings(diagnosticsSiteId = SiteId.R34V.value))
    }

    @Test
    fun homeSearchKeepsSingleSiteKindAndExplicitTagWithoutChangingOrdinarySearch() {
        val api = requireNotNull(browse)
        runOnUi { api.openHomeSearch(SiteId.IWARA, MediaKind.PHOTO) }
        runOnUi { api.openHomeSearch(SiteId.IWARA, MediaKind.VIDEO, "sky") }
        runOnUi { api.openHomeSearch(SiteId.NHENTAI, null) }
        assertEquals(listOf(
            RavenRoute.Search(sourceSiteId = SiteId.IWARA.value, initialMediaKind = "PHOTO"),
            RavenRoute.Search("sky", sourceSiteId = SiteId.IWARA.value, initialMediaKind = "VIDEO"),
            RavenRoute.Search(sourceSiteId = SiteId.NHENTAI.value),
        ), searches)
    }

    @Test
    fun browseNavigatorDelegatesSearchSafeCoverAndPlayerToTheHost() {
        val browseApi = requireNotNull(browse)
        val entryBefore = controller?.currentBackStackEntry?.id

        runOnUi { browseApi.openSearch(initialQuery = null, crossSite = false, sourceSiteId = SiteId.NHENTAI) }
        runOnUi { browseApi.toggleSafeCoverMode() }
        runOnUi {
            browseApi.openVideo(SiteId.R34V, "7", "https://rule34video.com/video/7/", "t", "c")
        }
        runOnUi { browseApi.openSiteChallenge(SiteId.EXHENTAI, "https://exhentai.org/") }

        assertEquals(RavenRoute.Search(sourceSiteId = SiteId.NHENTAI.value), searches.single())
        assertEquals(1, safeCoverToggles)
        assertEquals(SiteId.R34V, launched.single().siteId)
        assertEquals(entryBefore, controller?.currentBackStackEntry?.id)
    }

    @Test
    fun readerNavigatorPushesReaderAndGalleryRoutesAndForwardsWindowCalls() {
        val readerApi = RavenReaderNavigator(
            navController = requireNotNull(controller),
            siteRegistry = koinRegistry(),
            hostActions = hostActions,
            navigateReaderRoute = { readerRoutes += it },
            libraryNavigator = api(),
        )

        readerApi.setReaderBrightness(0.5f)
        assertEquals(0.5f, brightness, 0.0001f)
        assertEquals("com.raven.app.debug.files", readerApi.fileProviderAuthority)

        readerApi.openReader(
            siteId = SiteId.NHENTAI,
            mediaId = "1",
            url = "https://nhentai.net/g/1/",
            startPage = 2,
            offlineOnly = true,
            queueToken = null,
            parent = null,
        )
        assertEquals(
            RavenRoute.Reader(SiteId.NHENTAI.value, "1", "https://nhentai.net/g/1/", startPage = 2, offlineOnly = true),
            readerRoutes.single(),
        )

        runOnUi { readerApi.openGallery(SiteId.NHENTAI, "9", "https://nhentai.net/g/9/", false, queueToken = "q") }
        assertEquals(2, readerRoutes.size)
        assertEquals("q", readerRoutes.last().queueToken)

        runOnUi { readerApi.openGallery(SiteId.NHENTAI, "9", "https://nhentai.net/g/9/", false, queueToken = null) }
        assertDestination(RavenRoute.GalleryDetail(SiteId.NHENTAI.value, "9", "https://nhentai.net/g/9/"))

        runOnUi { readerApi.openAudioWork(SiteId.ASMR100, "RJ2", "https://asmr.one/work/RJ2", "t", "c") }
        assertEquals("RJ2", requireNotNull(controller?.currentBackStackEntry).toRoute<RavenRoute.AudioWork>().mediaId)

        readerApi.openVideo(SiteId.R34V, "3", "https://rule34video.com/video/3/", "t", "c")
        assertEquals(1, launched.size)
        assertEquals("3", launched.single().mediaId)

        readerApi.shareFiles(emptyList(), "image/png", "分享图集")
        assertEquals(listOf("分享图集"), sharedFiles)
    }

    @Test
    fun readerNavigatorResolvesTagAndAuthorFeedsThroughTheRegistry() {
        val registry = koinRegistry()
        val readerApi = RavenReaderNavigator(
            navController = requireNotNull(controller),
            siteRegistry = registry,
            hostActions = hostActions,
            navigateReaderRoute = { readerRoutes += it },
            libraryNavigator = api(),
        )

        runOnUi { readerApi.openTagFeed(SiteId.R34V, TagRef(slug = "mecha", label = "机甲")) }
        assertDestination(
            RavenRoute.SiteFeed(SiteId.R34V.value, query = "mecha", scope = "TAG", title = "机甲"),
        )

        runOnUi { readerApi.openAuthorFeed(SiteId.IWARA, AuthorRef(id = "creator-42", name = "Creator 42")) }
        assertDestination(
            RavenRoute.SiteFeed(SiteId.IWARA.value, query = "creator-42", scope = "AUTHOR", title = "Creator 42"),
        )

        runOnUi {
            readerApi.openWorkSearch(
                MediaItem(
                    siteId = SiteId.R34V,
                    id = "1",
                    url = "https://rule34video.com/video/1/",
                    kind = MediaKind.VIDEO,
                    title = "Demo Work",
                ),
            )
        }
        assertTrue(requireNotNull(controller?.currentBackStackEntry).destination.hasRoute<RavenRoute.Search>())
    }

    @Test
    fun readerNavigatorDeliversQueuedItemsThroughTheHost() {
        val readerApi = RavenReaderNavigator(
            navController = requireNotNull(controller),
            siteRegistry = koinRegistry(),
            hostActions = hostActions,
            navigateReaderRoute = { readerRoutes += it },
            libraryNavigator = api(),
        )
        val galleryItem = MediaItem(
            siteId = SiteId.NHENTAI,
            id = "5",
            url = "https://nhentai.net/g/5/",
            kind = MediaKind.COMIC,
            title = "Demo",
        )

        assertTrue(runBlockingDelivery { readerApi.deliverQueueItem(galleryItem, "token", offlineOnly = false) })
        assertEquals("token", readerRoutes.single().queueToken)

        val audioItem = galleryItem.copy(siteId = SiteId.ASMR100, kind = MediaKind.AUDIO)
        assertFalse(runBlockingDelivery { readerApi.deliverQueueItem(audioItem, "token", offlineOnly = true) })

        val videoItem = galleryItem.copy(siteId = SiteId.R34V, kind = MediaKind.VIDEO)
        assertTrue(runBlockingDelivery { readerApi.deliverQueueItem(videoItem, "token", offlineOnly = false) })
        assertEquals(SiteId.R34V, launched.last().siteId)
    }

    private fun <T> runBlockingDelivery(block: suspend () -> T): T =
        kotlinx.coroutines.runBlocking { block() }

    private fun koinRegistry(): SiteRegistry {
        val koinApp = koinApplication {
            modules(
                module {
                    single<HttpClientAdapter> {
                        object : HttpClientAdapter {
                            override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse =
                                SiteHttpResponse(code = 200, finalUrl = request.url, body = ByteArray(0))
                        }
                    }
                    single<SiteSessionStore> { InMemorySiteSessionStore() }
                },
                videoSitesModule,
                comicSitesModule,
                gallerySitesModule,
                audioSitesModule,
                novelSitesModule,
                appModule,
            )
        }
        return try {
            koinApp.koin.get<SiteRegistry>()
        } finally {
            koinApp.close()
        }
    }
}
