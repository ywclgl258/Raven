package com.raven.app.feature.browse

import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.dao.PrivateLibraryDao
import com.raven.app.core.database.dao.PrivateLibraryIdentity
import com.raven.app.core.database.datastore.SettingsDataStore
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteRegistry
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ExploreRecommendationCandidatesTest {
    @Test
    fun `failed first batch tries one bounded backup batch using only default feed requests`() = runTest {
        val plugins = (1..7).map { index ->
            plugin(SiteId("feed$index")) { request ->
                if (index < 4) throw IOException()
                FeedPage(listOf(sampleMediaItem(request.siteId, "work")))
            }
        }
        val result = source(plugins).load(null)
        assertNull(result.error)
        assertEquals(plugins.slice(3..5).map { it.id }, result.items.map { it.siteId })
        plugins.take(6).forEach { assertEquals(listOf(FeedRequest(siteId = it.id)), it.feedRequests) }
        assertTrue(plugins.last().feedRequests.isEmpty())
    }

    @Test
    fun `a successful active source avoids backup and filters locked sites and media`() = runTest {
        val active = SiteId.R34V
        val hidden = SiteId.EHENTAI
        val hiddenRows = listOf(PrivateLibraryIdentity(active.value, "private"))
        val settings = SettingsDataStore(InMemoryPreferencesDataStore())
        settings.sites.setSiteHidden(hidden, true)
        val policy = PrivateLibraryAccess(settings, object : PrivateLibraryDao {
            override fun observeHiddenLibrary() = flowOf(hiddenRows)
            override suspend fun readHiddenLibrary() = hiddenRows
        }, backgroundScope)
        val disallowed = listOf(plugin(hidden), plugin(SiteId.LOCAL), plugin(SiteId("gated"), gated = true))
        val others = (1..3).map { plugin(SiteId("other$it")) }
        val publicItem = sampleMediaItem(active, "public")
        val preferred = plugin(active) {
            FeedPage(listOf(publicItem, publicItem, sampleMediaItem(active, "private"), sampleMediaItem(hidden, "other")))
        }

        val result = source(disallowed + others + preferred, policy).load(active)
        assertEquals(listOf(publicItem), result.items)
        assertNull(result.error)
        assertEquals(listOf(FeedRequest(siteId = active)), preferred.feedRequests)
        assertTrue((disallowed + others.last()).all { it.feedRequests.isEmpty() })
    }

    @Test
    fun `no eligible sources and failed sources are distinct from a successful empty page`() = runTest {
        val gated = plugin(SiteId("gated"), gated = true)
        val noSource = source(listOf(gated)).load(gated.id)
        val timeout = plugin(SiteId("slow")) { awaitCancellation() }
        val failure = source(listOf(timeout)).load(null)
        val empty = source(listOf(plugin(SiteId("empty")))).load(null)

        assertTrue(listOf(noSource, failure, empty).all { it.items.isEmpty() })
        assertTrue(noSource.error.orEmpty().contains("没有可用"))
        assertTrue(failure.error.orEmpty().contains("失败"))
        assertNull(empty.error)
        assertTrue(gated.feedRequests.isEmpty())
    }

    @Test
    fun `cancellation propagates instead of starting backup requests`() = runTest {
        val cancelled = plugin(SiteId("cancelled")) { throw CancellationException("left tab") }
        val others = (1..3).map { plugin(SiteId("other$it")) }
        try {
            source(listOf(cancelled) + others).load(null)
            fail("Expected feed cancellation")
        } catch (expected: CancellationException) {
            assertEquals("left tab", expected.message)
        }
        assertTrue(others.last().feedRequests.isEmpty())
    }

    private fun source(plugins: List<FakeSitePlugin>, privacy: PrivateLibraryAccess? = null) =
        ExploreRecommendationCandidates(SiteRegistry(plugins), privacy)

    private fun plugin(
        id: SiteId,
        gated: Boolean = false,
        feed: suspend (FeedRequest) -> FeedPage = { FeedPage(emptyList()) },
    ) = FakeSitePlugin(
        SiteDescriptor(id = id, displayName = id.value, primaryKind = MediaKind.VIDEO, defaultHost = "example.invalid"),
        feedHandler = feed,
        requiresAuthGateFlag = gated,
    )
}
