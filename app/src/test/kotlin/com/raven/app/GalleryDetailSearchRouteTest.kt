package com.raven.app

import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.SiteRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GalleryDetailSearchRouteTest {

    @Test
    fun authorTapOpensCrossSiteSearchWithTrimmedDisplayName() {
        val author = AuthorRef(id = "author-1", name = "  Alice  ")

        assertEquals(
            RavenRoute.Search(initialQuery = "Alice", crossSite = true),
            authorSearchRoute(author, crossSite = true),
        )
    }

    @Test
    fun authorSingleSiteSearchFallsBackToIdWhenNameIsBlank() {
        val author = AuthorRef(id = " author-42 ", name = "   ")

        assertEquals(
            RavenRoute.Search(initialQuery = "author-42", crossSite = false),
            authorSearchRoute(author, crossSite = false),
        )
    }

    @Test
    fun tagSearchUsesCanonicalSlugInsteadOfTranslatedLabel() {
        val tag = TagRef(slug = " solo-female ", label = "单人女性", namespace = "female")

        assertEquals(
            RavenRoute.Search(initialQuery = "solo-female", crossSite = false),
            tagSearchRoute(tag, crossSite = false),
        )
        assertEquals(
            RavenRoute.Search(initialQuery = "solo-female", crossSite = true),
            tagSearchRoute(tag, crossSite = true),
        )
    }

    @Test
    fun tagSearchFallsBackToRawLabelWhenSlugIsMissing() {
        val tag = TagRef(slug = "", label = " solo female ")

        assertEquals(
            RavenRoute.Search(initialQuery = "solo female", crossSite = true),
            tagSearchRoute(tag, crossSite = true),
        )
    }

    @Test
    fun galleryTagSearchCarriesSourceSiteSoNonActiveSiteIsTargeted() {
        val tag = TagRef(slug = "blonde", label = "金发")

        assertEquals(
            RavenRoute.Search(initialQuery = "blonde", crossSite = false, sourceSiteId = SiteId.IWARA.value),
            tagSearchRoute(tag, crossSite = false, sourceSiteId = SiteId.IWARA),
        )
    }

    @Test
    fun galleryAuthorSearchCarriesSourceSiteSoNonActiveSiteIsTargeted() {
        val author = AuthorRef(id = "a-1", name = "Alice")

        assertEquals(
            RavenRoute.Search(initialQuery = "Alice", crossSite = false, sourceSiteId = SiteId.NHENTAI.value),
            authorSearchRoute(author, crossSite = false, sourceSiteId = SiteId.NHENTAI),
        )
    }

    @Test
    fun authorFeedRouteUsesSiteScopedAuthorFilterNotKeywordSearch() {
        // 作者点击必须落到站点内作者筛选（SiteFeed + scope=AUTHOR）。
        // 若退回关键词搜索，会把同名的其他作者作品一起返回（实测「福岡太郎」搜出「溫羅太郎」）。
        val registry = SiteRegistry(emptyList())
        val author = AuthorRef(id = "福岡太郎", name = "福岡太郎")

        val route = MainActivityIntentContract.resolveAuthorFeedRoute(registry, SiteId.MANGACOPY, author)

        assertEquals(SiteId.MANGACOPY.value, route.siteId)
        assertEquals(SearchScope.AUTHOR.name, route.scope)
        assertEquals("福岡太郎", route.query)
        assertNull("author tap must not carry a section", route.section)
    }
}
