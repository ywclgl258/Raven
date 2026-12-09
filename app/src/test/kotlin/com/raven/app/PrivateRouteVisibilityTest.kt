package com.raven.app

import android.app.Application
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.PrivateLibraryVisibility
import com.raven.app.core.database.dao.PrivateLibraryDao
import com.raven.app.core.database.dao.PrivateLibraryIdentity
import com.raven.app.core.database.datastore.SettingsDataStore
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SitePlugin
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Drives the real [PrivateLibraryAccess] policy through a fake hidden-media DAO so the route
 * visibility rules are exercised for hidden media, hidden shelves, and the unlocked session.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PrivateRouteVisibilityTest {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @After
    fun tearDown() {
        scope.cancel()
    }

    private class FakeDao(private val rows: List<PrivateLibraryIdentity>) : PrivateLibraryDao {
        override fun observeHiddenLibrary(): Flow<List<PrivateLibraryIdentity>> = flowOf(rows)
        override suspend fun readHiddenLibrary(): List<PrivateLibraryIdentity> = rows
    }

    private fun policy(rows: List<PrivateLibraryIdentity>, unlocked: Boolean = false): PrivateLibraryVisibility {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val dir = File(app.cacheDir, "private-visibility-${UUID.randomUUID()}").apply { mkdirs() }
        val dataStore = PreferenceDataStoreFactory.create(scope = scope) {
            File(dir, "raven_settings.preferences_pb")
        }
        val access = PrivateLibraryAccess(
            settings = SettingsDataStore(dataStore),
            dao = FakeDao(rows),
            scope = scope,
            restoreSyncTimeoutMs = 5_000L,
        )
        if (unlocked) access.unlock()
        return runBlocking { access.current(includeUnlocked = unlocked) }
    }

    private val plugin = object : SitePlugin {
        override val descriptor = SiteDescriptor(
            id = SiteId.NHENTAI,
            displayName = "NHentai",
            primaryKind = MediaKind.COMIC,
            defaultHost = "nhentai.net",
        )
    }

    private val hiddenRows = listOf(
        PrivateLibraryIdentity(siteId = SiteId.NHENTAI.value, targetId = "177013"),
        PrivateLibraryIdentity(siteId = null, targetId = "shelf-secret"),
    )

    @Test
    fun hiddenMediaAndShelvesAreBlockedUntilTheSessionUnlocks() {
        val locked = policy(hiddenRows)
        assertTrue(locked.hasPrivateData)
        assertFalse(locked.allows(RavenRoute.GalleryDetail(SiteId.NHENTAI.value, "177013", "https://nhentai.net/g/177013/")))
        assertFalse(locked.allows(RavenRoute.Reader(SiteId.NHENTAI.value, "177013", "https://nhentai.net/g/177013/")))
        assertFalse(locked.allows(RavenRoute.AudioWork(SiteId.NHENTAI.value, "177013", "https://nhentai.net/g/177013/")))
        assertFalse(locked.allows(RavenRoute.ShelfDetail(shelfId = "shelf-secret")))
        assertTrue(locked.allows(RavenRoute.ShelfDetail(shelfId = "shelf-public")))

        val unlocked = policy(hiddenRows, unlocked = true)
        assertTrue(unlocked.allows(RavenRoute.GalleryDetail(SiteId.NHENTAI.value, "177013", "https://nhentai.net/g/177013/")))
        assertTrue(unlocked.allows(RavenRoute.ShelfDetail(shelfId = "shelf-secret")))
    }

    @Test
    fun blankOrMissingSiteIdsFailClosedForMediaRoutes() {
        val locked = policy(emptyList())

        assertFalse(locked.allows(RavenRoute.GalleryDetail(siteId = "", mediaId = "1", url = "https://x/1")))
        assertFalse(locked.allows(RavenRoute.Reader(siteId = "", mediaId = "1", url = "https://x/1")))
        assertFalse(locked.allows(RavenRoute.NovelDetail(siteId = "", mediaId = "1", url = "https://x/1")))
        assertFalse(
            locked.allows(
                RavenRoute.NovelReader(siteId = "", mediaId = "1", novelUrl = "https://x/1", chapterId = "2", chapterUrl = "https://x/1/2"),
            ),
        )
        assertFalse(locked.allows(RavenRoute.VideoDetail(siteId = "", mediaId = "1", url = "https://x/1")))
        assertTrue(locked.allows(RavenRoute.GalleryDetail(SiteId.NHENTAI.value, "2", "https://nhentai.net/g/2/")))
    }

    @Test
    fun hiddenParentSeriesAlsoHidesTheReaderRoute() {
        val locked = policy(listOf(PrivateLibraryIdentity(SiteId.NHENTAI.value, "series-9")))

        assertFalse(
            locked.allows(
                RavenRoute.Reader(
                    siteId = SiteId.NHENTAI.value,
                    mediaId = "chapter-1",
                    url = "https://nhentai.net/g/chapter-1/",
                    parent = RavenRoute.ReaderParent("series-9", "Series", "https://nhentai.net/s/9"),
                ),
            ),
        )
        assertTrue(
            locked.allows(
                RavenRoute.Reader(
                    siteId = SiteId.NHENTAI.value,
                    mediaId = "chapter-1",
                    url = "https://nhentai.net/g/chapter-1/",
                ),
            ),
        )
    }

    @Test
    fun routeKindsOtherThanMediaAndShelvesFollowSiteAndRestoreRules() {
        val locked = policy(emptyList())

        assertTrue(locked.allows(RavenRoute.Home))
        assertTrue(locked.allows(RavenRoute.Search(sourceSiteId = SiteId.NHENTAI.value)))
        assertTrue(locked.allows(RavenRoute.Search(sourceSiteId = null)))
        assertTrue(locked.allows(RavenRoute.Downloads(siteId = SiteId.NHENTAI.value)))
        assertTrue(locked.allows(RavenRoute.Favorites()))
        assertTrue(locked.allows(RavenRoute.Subscriptions(siteId = SiteId.NHENTAI.value)))
        assertTrue(locked.allows(RavenRoute.SiteFeed(siteId = SiteId.NHENTAI.value)))
        assertTrue(locked.allows(RavenRoute.SiteDirectory(siteId = SiteId.NHENTAI.value, section = "channels")))
        assertTrue(locked.allows(RavenRoute.SiteFunctions(siteId = SiteId.NHENTAI.value)))
        assertTrue(locked.allows(RavenRoute.SiteAccount(siteId = SiteId.NHENTAI.value)))
        assertTrue(locked.allows(RavenRoute.Library(siteId = SiteId.NHENTAI.value)))
        assertTrue(locked.allows(RavenRoute.Settings(section = "privacy")))
        assertFalse(locked.allows(RavenRoute.BlockedTerms(SiteId.NHENTAI.value)))
    }

    @Test
    fun videoLookupRequiresBothDetailAndResultsToBeVisible() {
        val locked = policy(listOf(PrivateLibraryIdentity(SiteId.NHENTAI.value, "hidden-work")))
        val detail = RavenRoute.VideoDetail(SiteId.NHENTAI.value, "hidden-work", "https://nhentai.net/g/hidden-work/")

        assertFalse(locked.allows(RavenRoute.VideoLookup(detail = detail, results = RavenRoute.Search(initialQuery = "q"))))
        assertTrue(
            locked.allows(
                RavenRoute.VideoLookup(
                    detail = RavenRoute.VideoDetail(SiteId.NHENTAI.value, "ok", "https://nhentai.net/g/ok/"),
                    results = RavenRoute.Search(initialQuery = "q"),
                ),
            ),
        )
    }

    @Test
    fun sharedLinkPromptsAreFilteredByResolvedTargetAndPluginSite() {
        val locked = policy(listOf(PrivateLibraryIdentity(SiteId.NHENTAI.value, "177013")))

        assertFalse(
            locked.allows(
                SharedLinkPrompt(
                    rawText = "https://nhentai.net/g/177013/",
                    plugin = plugin,
                    resolved = ResolvedLink.Gallery(SiteId.NHENTAI, "177013", "https://nhentai.net/g/177013/"),
                ),
            ),
        )
        assertTrue(
            locked.allows(
                SharedLinkPrompt(
                    rawText = "https://nhentai.net/g/2/",
                    plugin = plugin,
                    resolved = ResolvedLink.Gallery(SiteId.NHENTAI, "2", "https://nhentai.net/g/2/"),
                ),
            ),
        )
        assertTrue(locked.allows(SharedLinkPrompt(rawText = "no link", plugin = null, resolved = null)))
        assertTrue(
            locked.allows(
                SharedLinkPrompt(
                    rawText = "directory",
                    plugin = plugin,
                    resolved = ResolvedLink.Directory(SiteId.NHENTAI, "channels", "https://nhentai.net/channels"),
                ),
            ),
        )
    }
}
