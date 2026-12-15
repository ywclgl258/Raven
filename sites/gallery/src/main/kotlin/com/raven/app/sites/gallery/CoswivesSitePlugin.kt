package com.raven.app.sites.gallery

import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSection
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.HomeFeed
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.GallerySource
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.SitePlugin

/**
 * CosWives (`https://coswives.com`) Next.js cosplay archive.
 *
 * Feed pages paginate with `?page=N`; search uses `?q=` and tags use `?tag=`. Detail pages
 * embed the complete `imagesArray` in the RSC Flight payload, while only a thumbnail subset
 * is present in the DOM.
 */
class CoswivesSitePlugin(
    private val http: HttpClientAdapter,
) : SitePlugin, FeedSource, SearchSource, LinkResolver {

    override val descriptor: SiteDescriptor = DESCRIPTOR
    override val feedSource: FeedSource = this
    override val gallerySource: GallerySource = CoswivesGallerySource(http, DESCRIPTOR)
    override val searchSource: SearchSource = this
    override val supportedScopes = descriptor.searchScopes.toSet()
    override val linkResolver: LinkResolver = this

    override fun supportedSorts(request: FeedRequest): List<FeedSort> = descriptor.feedSorts
    override fun supportedSearchSorts(scope: SearchScope): List<FeedSort> = listOf(FeedSort.NEWEST)

    override suspend fun loadHome(language: ComicLanguage): HomeFeed {
        val request = FeedRequest(siteId = id, section = LATEST_SECTION.id, page = 1, language = language)
        val page = loadFeed(request)
        return HomeFeed(
            siteId = id,
            heroItems = page.items.take(5),
            sections = listOf(
                FeedSection(LATEST_SECTION.id, LATEST_SECTION.title, items = page.items, seeAllRequest = request),
            ),
            primaryFeedPage = page,
            fromCache = page.fromCache,
            primaryFeedRequest = request,
        )
    }

    override suspend fun loadFeed(request: FeedRequest): FeedPage {
        val page = request.page.coerceAtLeast(1)
        val normalized = request.copy(page = page)
        val url = resolveFeedUrl(normalized)
            ?: throw SiteException.Unsupported("CosWives 不支持该列表路由", id)
        val (doc, fromCache) = fetchGalleryDocument(http, DESCRIPTOR, url)
        val items = CoswivesParsers.parseCards(doc, DESCRIPTOR)
        if (items.isEmpty() && !isSearchLike(normalized)) {
            throw SiteException.ParseError("列表结构不可识别，站点可能已改版", siteId = id)
        }
        val totalPages = CoswivesParsers.totalPages(doc)
        val hasMore = totalPages?.let { page < it } ?: false
        return FeedPage(
            items = items,
            nextPage = if (hasMore) page + 1 else null,
            hasMore = hasMore,
            totalPages = totalPages,
            title = feedTitle(normalized),
            fromCache = fromCache,
        )
    }

    override suspend fun search(request: FeedRequest): FeedPage {
        if (request.query.isNullOrBlank()) {
            if (request.scope == SearchScope.TAG) {
                throw SiteException.Unsupported("CosWives 标签搜索需要关键词", id)
            }
            return FeedPage(items = emptyList(), title = "CosWives 搜索")
        }
        return loadFeed(request)
    }

    override fun canHandle(url: String): Boolean = parseSiteUri(url) != null

    override fun canonicalize(url: String): String? = when (val link = resolve(url)) {
        is ResolvedLink.Gallery -> link.canonicalUrl
        is ResolvedLink.Feed -> resolveFeedUrl(link.request)
        else -> null
    }

    override fun resolve(url: String): ResolvedLink? {
        CoswivesParsers.postId(url, DESCRIPTOR)?.let { postId ->
            return ResolvedLink.Gallery(id, postId, "$BASE_URL/post/$postId")
        }
        val uri = parseSiteUri(url) ?: return null
        val params = GalleryUrlUtils.queryParameters(uri)
        val page = params["page"]?.toIntOrNull()?.takeIf { it > 0 } ?: 1
        val query = params["q"]?.trim()?.takeIf { it.isNotEmpty() }
        val tag = params["tag"]?.trim()?.takeIf { it.isNotEmpty() }
        val path = uri.rawPath.orEmpty().trimEnd('/').ifEmpty { "/" }
        return when {
            path == "/popular" -> ResolvedLink.Feed(
                FeedRequest(id, section = POPULAR_SECTION.id, sort = FeedSort.POPULAR, page = page),
            )
            path == "/" && query != null -> ResolvedLink.Feed(FeedRequest(id, query = query, page = page))
            path == "/" && tag != null -> ResolvedLink.Feed(
                FeedRequest(id, query = tag, scope = SearchScope.TAG, page = page),
            )
            path == "/" -> ResolvedLink.Feed(FeedRequest(id, section = LATEST_SECTION.id, page = page))
            else -> null
        }
    }

    internal fun resolveFeedUrl(request: FeedRequest): String? {
        val page = request.page.coerceAtLeast(1)
        val query = request.query?.trim().orEmpty()
        val section = request.section?.trim().orEmpty()
        if (!request.category.isNullOrBlank()) return null
        if (request.scope !in setOf(SearchScope.ALL, SearchScope.TAG)) return null
        if (request.sort !in setOf(FeedSort.DEFAULT, FeedSort.NEWEST, FeedSort.POPULAR)) return null
        if (query.isNotEmpty()) {
            val encoded = HtmlUrlCleaner.encodeQueryParam(query)
            val param = if (request.scope == SearchScope.TAG) "tag" else "q"
            return "$BASE_URL/?$param=$encoded" + if (page > 1) "&page=$page" else ""
        }
        if (request.scope == SearchScope.TAG) return null
        return when {
            section == POPULAR_SECTION.id || request.sort == FeedSort.POPULAR ->
                "$BASE_URL/popular" + if (page > 1) "?page=$page" else ""
            section.isBlank() || section == LATEST_SECTION.id ->
                "$BASE_URL/" + if (page > 1) "?page=$page" else ""
            else -> null
        }
    }

    private fun feedTitle(request: FeedRequest): String {
        val query = request.query?.trim().orEmpty()
        if (query.isNotEmpty()) {
            return if (request.scope == SearchScope.TAG) "标签：$query" else "搜索：$query"
        }
        return if (request.section == POPULAR_SECTION.id || request.sort == FeedSort.POPULAR) {
            POPULAR_SECTION.title
        } else {
            LATEST_SECTION.title
        }
    }

    private fun isSearchLike(request: FeedRequest): Boolean =
        !request.query.isNullOrBlank() || request.scope == SearchScope.TAG

    private fun parseSiteUri(url: String): java.net.URI? {
        val uri = GalleryUrlUtils.parseUri(url) ?: return null
        val scheme = uri.scheme?.lowercase().orEmpty()
        if (scheme != "https" && scheme != "http") return null
        if (!DESCRIPTOR.matchesHost(uri.host.orEmpty())) return null
        if (!uri.rawUserInfo.isNullOrEmpty()) return null
        if (uri.port != -1 && uri.port != 443 && uri.port != 80) return null
        return uri
    }

    companion object {
        internal const val BASE_URL = CoswivesParsers.BASE_URL

        internal val LATEST_SECTION = SiteSectionSpec("latest", "最新写真", mediaKind = MediaKind.PHOTO)
        internal val POPULAR_SECTION = SiteSectionSpec(
            "popular",
            "热门写真",
            defaultSort = FeedSort.POPULAR,
            mediaKind = MediaKind.PHOTO,
        )

        val DESCRIPTOR = SiteDescriptor(
            id = SiteId.COSWIVES,
            displayName = "CosWives",
            shortName = "CosWives",
            primaryKind = MediaKind.PHOTO,
            supportedKinds = setOf(MediaKind.PHOTO),
            defaultHost = CoswivesParsers.HOST,
            capabilities = setOf(
                SiteCapability.FEED,
                SiteCapability.EXPLORE,
                SiteCapability.SEARCH,
                SiteCapability.TAGS,
                SiteCapability.AUTHORS,
            ),
            feedSorts = listOf(FeedSort.NEWEST, FeedSort.POPULAR),
            sections = listOf(LATEST_SECTION, POPULAR_SECTION),
            searchScopes = listOf(SearchScope.ALL, SearchScope.TAG),
            networkProfile = SiteNetworkProfile(
                userAgent = SiteNetworkProfile.DESKTOP_WINDOWS_UA,
                referer = "$BASE_URL/",
                mediaReferer = "$BASE_URL/",
                mediaDomains = CoswivesParsers.MEDIA_HOSTS,
            ),
        )
    }
}
