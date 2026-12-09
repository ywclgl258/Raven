package com.raven.app

import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.raven.app.core.media.download.VideoDownloadService
import com.raven.app.core.media.playback.AudioPlaybackController
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteId
import com.raven.app.core.network.NetworkQualifiers
import com.raven.app.core.network.SiteErrorReporter
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.SiteSessionStore
import com.raven.app.sites.audio.audioSitesModule
import com.raven.app.sites.comic.comicSitesModule
import com.raven.app.sites.gallery.gallerySitesModule
import com.raven.app.sites.novel.novelSitesModule
import com.raven.app.sites.video.videoSitesModule
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.KoinApplication
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Verifies the incoming-intent contract that turns one launch intent into exactly one pending
 * host action, including the launch proof and the one-shot extras it must consume.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class MainIncomingActionTest {

    private lateinit var koin: KoinApplication
    private lateinit var registry: SiteRegistry
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        koin = koinApplication {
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
        registry = koin.koin.get<SiteRegistry>()
    }

    @After
    fun tearDown() {
        koin.close()
    }

    @Test
    fun downloadsExtraOpensTheDownloadsRouteAndIsConsumed() {
        val intent = Intent(context, MainActivity::class.java)
            .putExtra(VideoDownloadService.EXTRA_OPEN_DOWNLOADS, true)

        val action = requireNotNull(mainIncomingAction(intent, expected = null, registry = registry))

        assertArrayEquals(mainLaunchProof("downloads"), action.proof)
        assertEquals(PendingActions(route = RavenRoute.Downloads()), action.update(PendingActions()))
        action.consume()
        assertFalse(intent.hasExtra(VideoDownloadService.EXTRA_OPEN_DOWNLOADS))
    }

    @Test
    fun activeAudioExtraFlagsTheAudioShortcutAndIsConsumed() {
        val intent = Intent(context, MainActivity::class.java)
            .putExtra(AudioPlaybackController.EXTRA_OPEN_ACTIVE_AUDIO_WORK, true)

        val action = requireNotNull(mainIncomingAction(intent, expected = null, registry = registry))

        assertArrayEquals(mainLaunchProof("audio"), action.proof)
        assertTrue(action.update(PendingActions()).audio)
        action.consume()
        assertFalse(intent.hasExtra(AudioPlaybackController.EXTRA_OPEN_ACTIVE_AUDIO_WORK))
    }

    @Test
    fun updateInboxActionNavigatesToTheInboxAndClearsTheAction() {
        val intent = Intent(context, MainActivity::class.java)
            .setAction(RavenUpdateNotifications.ACTION_OPEN_INBOX)

        val action = requireNotNull(mainIncomingAction(intent, expected = null, registry = registry))

        assertArrayEquals(mainLaunchProof("inbox"), action.proof)
        assertEquals(RavenRoute.GlobalInbox, action.update(PendingActions()).route)
        action.consume()
        assertNull(intent.action)
    }

    @Test
    fun authorizedNavigateIntentCarriesTheRecoverableRouteProof() {
        val intent = MainActivityIntentContract.createNavigateIntent(context, RavenRoute.Settings(section = "privacy"))

        val action = requireNotNull(mainIncomingAction(intent, expected = null, registry = registry))

        assertArrayEquals(MainActivityIntentContract.navigationRecoveryProof(intent), action.proof)
        assertEquals(RavenRoute.Settings(section = "privacy"), action.update(PendingActions()).route)
        action.consume()
        assertNull(intent.getStringExtra(MainActivityIntentContract.EXTRA_NAVIGATE_ROUTE))
    }

    @Test
    fun outgoingProofRestoresTheRouteOnlyForTheMatchingExpectation() {
        val intent = MainActivityIntentContract.createNavigateIntent(context, RavenRoute.Favorites())
        val proof = requireNotNull(MainActivityIntentContract.navigationRecoveryProof(intent))

        val recovered = requireNotNull(mainIncomingAction(intent, expected = proof, registry = registry))
        assertEquals(RavenRoute.Favorites(), recovered.update(PendingActions()).route)

        assertNull(mainIncomingAction(intent, expected = byteArrayOf(1, 2, 3), registry = registry))
    }

    @Test
    fun signedRouteWithoutAnInternalTokenIsRejected() {
        val intent = Intent(context, MainActivity::class.java)
            .putExtra(
                MainActivityIntentContract.EXTRA_NAVIGATE_ROUTE,
                MainActivityIntentContract.encodeRoute(RavenRoute.History),
            )

        assertNull(mainIncomingAction(intent, expected = null, registry = registry))
    }

    @Test
    fun sharedTextResolvesToAPluginPromptWithAShareProof() {
        val text = "看看这个 https://nhentai.net/g/177013/ "
        val intent = Intent(context, MainActivity::class.java)
            .setAction(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, text)

        val action = requireNotNull(mainIncomingAction(intent, expected = null, registry = registry))

        assertArrayEquals(mainLaunchProof("share", text.trim()), action.proof)
        val prompt = requireNotNull(action.update(PendingActions()).share)
        assertEquals(SiteId.NHENTAI, prompt.plugin?.id)
        assertTrue(prompt.resolved is ResolvedLink.Gallery)
        assertEquals("177013", (prompt.resolved as ResolvedLink.Gallery).id)
        assertEquals(MediaKind.COMIC, prompt.plugin?.descriptor?.primaryKind)
        assertEquals(text.trim(), prompt.rawText)
    }

    @Test
    fun unrelatedIntentsProduceNoPendingAction() {
        assertNull(mainIncomingAction(Intent(context, MainActivity::class.java), null, registry))
        assertNull(
            mainIncomingAction(
                Intent(context, MainActivity::class.java).setAction(Intent.ACTION_SEND),
                null,
                registry,
            ),
        )
    }

    @Test
    fun pendingActionsSnapshotKeepsOnlyTheSerializableShareText() {
        val prompt = registry.sharedLinkPrompt("https://nhentai.net/g/177013/")

        val snapshot = PendingActions(route = RavenRoute.Home, share = prompt, audio = true).toSnapshot()

        assertEquals(RavenRoute.Home, snapshot.route)
        assertEquals("https://nhentai.net/g/177013/", snapshot.sharedText)
        assertTrue(snapshot.openActiveAudio)
    }
}
