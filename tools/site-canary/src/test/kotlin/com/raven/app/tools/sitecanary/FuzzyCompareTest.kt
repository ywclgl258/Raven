package com.raven.app.tools.sitecanary

import com.raven.app.core.common.SearchQueryProfile
import com.raven.app.core.common.SearchScriptHint
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.SitePlugin
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FuzzyCompareTest {
    private fun descriptor(
        id: SiteId = SiteId.R34V,
        capabilities: Set<SiteCapability> = setOf(SiteCapability.SEARCH),
        networkProfile: SiteNetworkProfile = SiteNetworkProfile(),
    ) = SiteDescriptor(
        id = id,
        displayName = "Demo",
        primaryKind = MediaKind.VIDEO,
        defaultHost = "${id.value}.example",
        capabilities = capabilities,
        searchScopes = listOf(SearchScope.ALL),
        networkProfile = networkProfile,
    )

    private fun item(current: SiteDescriptor, id: String, title: String, tags: List<TagRef> = emptyList()) = MediaItem(
        siteId = current.id,
        id = id,
        url = "https://${current.id.value}.example/item/$id",
        kind = MediaKind.VIDEO,
        title = title,
        tags = tags,
    )

    private fun plugin(
        current: SiteDescriptor = descriptor(),
        profile: SearchQueryProfile = SearchQueryProfile(enabled = true, scriptHint = SearchScriptHint.ENGLISH_DOMINANT),
        search: (FeedRequest) -> FeedPage,
    ): SitePlugin = object : SitePlugin {
        override val descriptor: SiteDescriptor = current
        override val feedSource: FeedSource? = null
        override val searchSource: SearchSource = object : SearchSource {
            override val searchQueryProfile = profile
            override val supportedScopes = setOf(SearchScope.ALL)
            override suspend fun search(request: FeedRequest): FeedPage = search(request)
        }
    }

    @Test
    fun `skips plugins without a search source or with a disabled profile`() = runTest {
        val noSearch = object : SitePlugin {
            override val descriptor: SiteDescriptor = descriptor(SiteId.R34V)
        }
        val disabled = plugin(profile = SearchQueryProfile()) { FeedPage(emptyList()) }
        val report = FuzzyCompare.run(listOf(noSearch, disabled))

        assertEquals(2, report.skipped)
        assertEquals(0, report.compared)
        assertEquals(listOf("no-search-source", "profile-disabled"), report.sites.map { it.note })
    }

    @Test
    fun `skips age gated and authentication required sites`() = runTest {
        val age = plugin(
            current = descriptor(SiteId.R34V, capabilities = setOf(SiteCapability.SEARCH, SiteCapability.AGE_CONFIRMATION)),
        ) { FeedPage(emptyList()) }
        val auth = plugin(
            current = descriptor(SiteId.R34V, networkProfile = SiteNetworkProfile(requiresAuthGate = true)),
        ) { FeedPage(emptyList()) }
        val report = FuzzyCompare.run(listOf(age, auth))

        assertEquals(listOf("age-confirmation-required", "authentication-required"), report.sites.map { it.note })
    }

    @Test
    fun `exact hit reports without issuing a rewritten request`() = runTest {
        var calls = 0
        val current = descriptor()
        val report = FuzzyCompare.run(
            listOf(plugin(current) { calls++; FeedPage(listOf(item(current, "1", "stocking clip"))) }),
        )

        val site = report.sites.single()
        assertEquals("exact-hit", site.outcome)
        assertEquals(1, site.exactItems)
        assertEquals("hit", site.exactOutcome)
        assertEquals(1, calls)
        assertEquals(1, report.exactHitSites)
        assertEquals(0, report.recoveredSites)
    }

    @Test
    fun `exact error is reported as failure with the exception note`() = runTest {
        val report = FuzzyCompare.run(listOf(plugin { throw SiteException.Network("boom", SiteId.R34V) }))

        val site = report.sites.single()
        assertEquals("exact-error", site.outcome)
        assertEquals("error", site.exactOutcome)
        assertEquals("Network: boom", site.note)
        assertEquals(1, report.exactErrorSites)
    }

    @Test
    fun `empty exact search is recovered by rewritten candidate and scored for relevance`() = runTest {
        val current = descriptor(SiteId.NHENTAI)
        val report = FuzzyCompare.run(
            listOf(
                plugin(current, SearchQueryProfile(enabled = true, scriptHint = SearchScriptHint.ZH_HANT)) { request ->
                    when {
                        request.query == "触手" -> FeedPage(emptyList())
                        request.query == "觸手" -> FeedPage(
                            listOf(item(current, "1", "觸手 作品", listOf(TagRef("tentacles", "tentacles")))),
                        )
                        else -> FeedPage(emptyList())
                    }
                },
            ),
        )

        val site = report.sites.single()
        assertEquals("recovered", site.outcome)
        assertEquals("觸手", site.candidate)
        assertEquals(1, site.fuzzyItems)
        assertEquals(1, site.relevantItems)
        assertEquals(1, report.recoveredSites)
        assertEquals(1, report.recoveredByScriptSites)
        assertEquals(1.0, report.relevantRatio, 0.0)
    }

    @Test
    fun `empty exact search whose rewritten candidate stays empty reports still empty`() = runTest {
        val report = FuzzyCompare.run(listOf(plugin { FeedPage(emptyList()) }))

        val site = report.sites.single()
        assertEquals("still-empty", site.outcome)
        assertEquals("stockings", site.candidate)
        assertEquals(1, report.exactEmptySites)
        assertEquals(1, report.stillEmptySites)
        assertEquals(0, report.recoveredSites)
    }

    @Test
    fun `recovered site with irrelevant items lowers relevant ratio`() = runTest {
        val current = descriptor(SiteId.NHENTAI)
        val report = FuzzyCompare.run(
            listOf(
                plugin(current, SearchQueryProfile(enabled = true, scriptHint = SearchScriptHint.ZH_HANT)) { request ->
                    when {
                        request.query == "触手" -> FeedPage(emptyList())
                        request.query == "觸手" -> FeedPage(
                            listOf(item(current, "1", "unrelated"), item(current, "2", "another")),
                        )
                        else -> FeedPage(emptyList())
                    }
                },
            ),
        )

        val site = report.sites.single()
        assertEquals("recovered", site.outcome)
        assertEquals(2, site.fuzzyItems)
        assertEquals(0, site.relevantItems)
        assertEquals(0.0, report.relevantRatio, 0.0)
        assertTrue(report.recoveredSites == 1)
    }
}
