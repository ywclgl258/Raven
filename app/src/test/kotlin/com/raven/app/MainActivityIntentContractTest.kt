package com.raven.app

import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MainActivityIntentContractTest {
    private val siteId: SiteId = SiteId.NHENTAI
    private val tagUrl = "https://nhentai.example/tag/shared"

    private fun plugin(withResolver: Boolean = true) = object : SitePlugin {
        override val descriptor = SiteDescriptor(
            id = siteId,
            displayName = "Nhentai",
            primaryKind = MediaKind.PHOTO,
            supportedKinds = setOf(MediaKind.PHOTO),
            defaultHost = "nhentai.example",
            searchScopes = listOf(SearchScope.ALL, SearchScope.TAG, SearchScope.CHARACTER),
        )

        override val searchSource: SearchSource? = object : SearchSource {
            override suspend fun search(request: FeedRequest): FeedPage = FeedPage(emptyList())
            override val supportedScopes: Set<SearchScope> =
                setOf(SearchScope.ALL, SearchScope.TAG, SearchScope.CHARACTER)
        }

        override val linkResolver: LinkResolver? = if (withResolver) {
            object : LinkResolver {
                override fun canHandle(url: String): Boolean = url == tagUrl
                override fun canonicalize(url: String): String? = url.takeIf(::canHandle)
                override fun resolve(url: String): ResolvedLink? = if (canHandle(url)) {
                    ResolvedLink.Feed(
                        FeedRequest(
                            siteId = siteId,
                            query = "shared tag",
                            scope = SearchScope.TAG,
                            sort = FeedSort.POPULAR,
                            page = 3,
                            mediaKind = MediaKind.PHOTO,
                            advancedFilters = AdvancedSearchFilters(includeTags = listOf("shared tag")),
                        ),
                    )
                } else {
                    null
                }
            }
        } else {
            null
        }
    }

    @Test
    fun `resolved tag links keep media kind sort page and include tags`() {
        val registry = SiteRegistry(listOf(plugin()))
        val tag = TagRef(slug = "shared tag", label = "Shared Tag", url = tagUrl)

        val route = MainActivityIntentContract.resolveTagFeedRoute(registry, siteId, tag)

        assertEquals(siteId.value, route.siteId)
        assertEquals("shared tag", route.query)
        assertEquals(SearchScope.TAG.name, route.scope)
        assertEquals("Shared Tag", route.title)
        assertEquals(FeedSort.POPULAR.name, route.sort)
        assertEquals(3, route.page)
        assertEquals(MediaKind.PHOTO.name, route.mediaKind)
        assertEquals(listOf("shared tag"), route.includeTags)
    }

    @Test
    fun `unresolved character tags keep CHARACTER scope only when the site supports it`() {
        val registry = SiteRegistry(listOf(plugin()))
        val character = TagRef(slug = "alice", label = "Alice", namespace = "character")

        val route = MainActivityIntentContract.resolveTagFeedRoute(registry, siteId, character)

        assertEquals("alice", route.query)
        assertEquals(SearchScope.CHARACTER.name, route.scope)
        assertEquals("Alice", route.title)
        assertNull(route.sort)
        assertNull(route.page)
        assertNull(route.mediaKind)

        val fallback = MainActivityIntentContract.resolveTagFeedRoute(
            SiteRegistry(listOf(plugin(withResolver = false))),
            siteId,
            TagRef(slug = "alice", label = "Alice", namespace = "character", url = tagUrl),
        )
        assertEquals(SearchScope.CHARACTER.name, fallback.scope)
    }

    @Test
    fun `unresolved plain tags fall back to TAG scope`() {
        fun routeFor(pluginSite: SitePlugin): RavenRoute.SiteFeed = MainActivityIntentContract.resolveTagFeedRoute(
            SiteRegistry(listOf(pluginSite)),
            siteId,
            TagRef(slug = "plain", label = "Plain"),
        )

        // A character tag on a site without CHARACTER support must not leak that scope.
        val noCharacter = object : SitePlugin {
            override val descriptor = SiteDescriptor(
                id = siteId,
                displayName = "Nhentai",
                primaryKind = MediaKind.COMIC,
                defaultHost = "nhentai.example",
                searchScopes = listOf(SearchScope.ALL, SearchScope.TAG),
            )
            override val searchSource: SearchSource? = object : SearchSource {
                override suspend fun search(request: FeedRequest): FeedPage = FeedPage(emptyList())
                override val supportedScopes: Set<SearchScope> = setOf(SearchScope.ALL, SearchScope.TAG)
            }
        }

        assertEquals(SearchScope.TAG.name, routeFor(noCharacter).scope)
        assertEquals(
            SearchScope.TAG.name,
            MainActivityIntentContract.resolveTagFeedRoute(
                SiteRegistry(listOf(noCharacter)),
                siteId,
                TagRef(slug = "alice", label = "Alice", namespace = "character"),
            ).scope,
        )
    }
}