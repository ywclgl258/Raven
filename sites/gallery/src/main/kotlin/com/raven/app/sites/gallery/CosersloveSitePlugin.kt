package com.raven.app.sites.gallery

import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.DirectoryEntry
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSection
import com.raven.app.core.model.HomeFeed
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.sitespi.DirectorySource
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.GallerySource
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.SitePlugin
import java.util.Locale

/**
 * CosersLove (`https://coserslove.com`) photo/gallery plugin.
 *
 * HTML routes are protected by Cloudflare challenges; `CHALLENGE_VERIFICATION` plus
 * `useBrowserChallengeHtml` let the app reuse a user-verified session (visible WebView) through
 * both OkHttp and, if needed, a headless WebView sharing the same profile. Images are served
 * directly from `img.coserslove.com` as md/lg/xl.avif.
 */
class CosersloveSitePlugin(
    httpClient: HttpClientAdapter,
) : SitePlugin, FeedSource, SearchSource, DirectorySource, LinkResolver {

    override val descriptor: SiteDescriptor = CosersloveSections.DESCRIPTOR
    override val feedSource: FeedSource = this
    override val searchSource: SearchSource = this
    override val directorySource: DirectorySource = this
    override val linkResolver: LinkResolver = this

    private val http = CosersloveHttp(httpClient, id)
    private val routes = CosersloveRoutes(descriptor, id)
    override val gallerySource: GallerySource = CosersloveGallerySource(http, routes, descriptor, id)

    override val supportedScopes: Set<SearchScope> = descriptor.searchScopes.toSet()

    override suspend fun loadHome(language: ComicLanguage): HomeFeed {
        val request = FeedRequest(siteId = id, section = CosersloveSections.LATEST, language = language)
        val page = loadFeed(request)
        return HomeFeed(
            siteId = id,
            heroItems = page.items.take(5),
            sections = listOf(
                FeedSection(
                    id = CosersloveSections.LATEST,
                    title = CosersloveSections.LATEST_SECTION.title,
                    items = page.items,
                    seeAllRequest = request,
                ),
            ),
            primaryFeedPage = page,
            fromCache = page.fromCache,
        )
    }

    override suspend fun loadFeed(request: FeedRequest): FeedPage {
        if (!request.query.isNullOrBlank()) return search(request)
        val page = request.page.coerceAtLeast(1)
        val normalized = request.copy(page = page)
        val route = routes.feedRoute(normalized)
            ?: throw SiteException.Unsupported("Cosers爱 当前列表路由暂不可用", id)
        val (doc, fromCache) = http.fetchDocument(CosersloveSite.ORIGIN + route.path)
        return CosersloveListingParser.parseListing(
            document = doc,
            descriptor = descriptor,
            page = page,
            expectedBasePath = route.basePath,
            fromCache = fromCache,
            title = routes.feedTitle(normalized),
        )
    }

    override suspend fun search(request: FeedRequest): FeedPage {
        val trimmed = request.query?.trim().orEmpty()
        if (trimmed.isEmpty()) return FeedPage(items = emptyList())
        val page = request.page.coerceAtLeast(1)
        if (request.scope == SearchScope.AUTHOR && CosersloveSite.isUuid(trimmed)) {
            return loadFeed(
                request.copy(
                    section = CosersloveSections.COSER,
                    category = trimmed.lowercase(Locale.ROOT),
                    query = null,
                    page = page,
                ),
            )
        }
        val encodedQuery = HtmlUrlCleaner.encodeQueryParam(trimmed)
        val path = if (page > 1) "/search?q=$encodedQuery&page=$page" else "/search?q=$encodedQuery"
        val (doc, fromCache) = http.fetchDocument(CosersloveSite.ORIGIN + path)
        return CosersloveListingParser.parseListing(
            document = doc,
            descriptor = descriptor,
            page = page,
            expectedBasePath = "/search",
            fromCache = fromCache,
            allowEmptyMainSearch = true,
            title = "搜索：$trimmed",
        )
    }

    override suspend fun loadDirectory(section: String, page: Int, query: String?): List<DirectoryEntry> {
        val normalizedSection = section.trim().lowercase(Locale.ROOT)
        if (normalizedSection !in CosersloveSections.DIRECTORY_SECTION_IDS) {
            throw SiteException.Unsupported("Cosers爱 不支持目录分区：$section", id)
        }
        val safePage = page.coerceAtLeast(1)
        val path = if (safePage > 1) "/$normalizedSection/page/$safePage" else "/$normalizedSection"
        val (doc, _) = http.fetchDocument(CosersloveSite.ORIGIN + path)
        val entries = CosersloveDirectoryParser.parseDirectory(doc, normalizedSection, descriptor)
        val needle = query?.trim().orEmpty()
        if (needle.isEmpty()) return entries
        return entries.filter { entry ->
            entry.title.contains(needle, ignoreCase = true) || entry.id.contains(needle, ignoreCase = true)
        }
    }

    override fun directorySections(): List<SiteSectionSpec> = CosersloveSections.DIRECTORY_SECTIONS

    override fun canHandle(url: String): Boolean = routes.canHandle(url)

    override fun canonicalize(url: String): String? = routes.canonicalize(url)

    override fun resolve(url: String): ResolvedLink? = routes.resolve(url)
}
