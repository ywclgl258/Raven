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
import com.raven.app.core.sitespi.MediaTransportHook
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.VideoSource

/**
 * Coser.tv (`https://coser.tv`) DUAL-MEDIA cosplay video & photo site.
 *
 * Resolves embedded Streamtape pages into direct HTTP Range-compatible MP4 streams via [videoSource]
 * and exposes each post's standalone photos or video-still previews via [gallerySource].
 */
class CoserTvSitePlugin(
    private val http: HttpClientAdapter,
) : SitePlugin, FeedSource, SearchSource, LinkResolver {

    override val descriptor: SiteDescriptor = DESCRIPTOR
    override val feedSource: FeedSource = this
    override val videoSource: VideoSource = CoserTvVideoSource(http, DESCRIPTOR)
    override val gallerySource: GallerySource = CoserTvGallerySource(http, DESCRIPTOR)
    override val searchSource: SearchSource = this
    override val linkResolver: LinkResolver = this

    override val mediaTransportHook: MediaTransportHook = object : MediaTransportHook {
        override fun extraMediaHeaders(url: String): Map<String, String> =
            if (StreamtapeExtractor.isStreamtapeUrl(url)) {
                mapOf(
                    "Referer" to CoserTvVideoSource.STREAMTAPE_REFERER,
                    "User-Agent" to DESCRIPTOR.networkProfile.userAgent,
                )
            } else {
                emptyMap()
            }
    }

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
            ?: throw SiteException.Unsupported("Coser.tv 不支持该列表路由", id)
        val (doc, fromCache) = fetchGalleryDocument(http, DESCRIPTOR, url)
        val items = CoserTvParsers.parseCards(doc, DESCRIPTOR)
        if (items.isEmpty() && !isSearchLike(normalized)) {
            throw SiteException.ParseError("列表结构不可识别，站点可能已改版", siteId = id)
        }
        val totalPages = CoserTvParsers.totalPages(doc)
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
                throw SiteException.Unsupported("Coser.tv 标签搜索需要关键词", id)
            }
            return FeedPage(items = emptyList(), title = "Coser.tv 搜索")
        }
        return loadFeed(request)
    }

    override fun canHandle(url: String): Boolean = parseSiteUri(url) != null

    override fun canonicalize(url: String): String? = when (val link = resolve(url)) {
        is ResolvedLink.Video -> link.canonicalUrl
        is ResolvedLink.Gallery -> link.canonicalUrl
        is ResolvedLink.Feed -> resolveFeedUrl(link.request)
        else -> null
    }

    override fun resolve(url: String): ResolvedLink? {
        CoserTvParsers.postId(url, DESCRIPTOR)?.let { postId ->
            val videoIdx = CoserTvParsers.videoFragmentIndex(url)
            val resolvedId = if (videoIdx != null && videoIdx > 1) "$postId#video-$videoIdx" else postId
            val resolvedUrl = if (videoIdx != null && videoIdx > 1) "$BASE_URL/post/$postId/#video-$videoIdx" else "$BASE_URL/post/$postId/"
            return ResolvedLink.Video(id, resolvedId, resolvedUrl)
        }
        val uri = parseSiteUri(url) ?: return null
        val params = GalleryUrlUtils.queryParameters(uri)
        val page = params["page"]?.toIntOrNull()?.takeIf { it > 0 } ?: 1
        val segments = GalleryUrlUtils.pathSegments(uri)
        val path = uri.rawPath.orEmpty().trimEnd('/').ifEmpty { "/" }
        return when {
            segments.size >= 2 && segments[0].equals("tag", ignoreCase = true) -> ResolvedLink.Feed(
                FeedRequest(id, query = segments[1], scope = SearchScope.TAG, page = page),
            )
            path == "/search" -> params["q"]?.trim()?.takeIf { it.isNotEmpty() }?.let { query ->
                ResolvedLink.Feed(FeedRequest(id, query = query, page = page))
            }
            path == "/trending" -> ResolvedLink.Feed(
                FeedRequest(id, section = TRENDING_SECTION.id, sort = FeedSort.TRENDING, page = page),
            )
            path == "/most-viewed" -> ResolvedLink.Feed(
                FeedRequest(id, section = MOST_VIEWED_SECTION.id, sort = FeedSort.VIEWS, page = page),
            )
            path == "/latest" || path == "/" -> ResolvedLink.Feed(
                FeedRequest(id, section = LATEST_SECTION.id, page = page),
            )
            else -> null
        }
    }

    internal fun resolveFeedUrl(request: FeedRequest): String? {
        val page = request.page.coerceAtLeast(1)
        val query = request.query?.trim().orEmpty()
        if (!request.category.isNullOrBlank()) return null
        if (request.scope !in setOf(SearchScope.ALL, SearchScope.TAG)) return null
        if (request.sort !in setOf(FeedSort.DEFAULT, FeedSort.NEWEST, FeedSort.TRENDING, FeedSort.VIEWS)) return null
        if (query.isNotEmpty()) {
            return if (request.scope == SearchScope.TAG) {
                "$BASE_URL/tag/${HtmlUrlCleaner.encodePathSegment(query)}/" + pageSuffix(page, "?")
            } else {
                "$BASE_URL/search/?q=${HtmlUrlCleaner.encodeQueryParam(query)}" + pageSuffix(page, "&")
            }
        }
        if (request.scope == SearchScope.TAG) return null
        val path = sectionPath(request) ?: return null
        return "$BASE_URL$path" + pageSuffix(page, "?")
    }

    private fun sectionPath(request: FeedRequest): String? {
        val section = request.section?.trim().orEmpty()
        return when {
            section == TRENDING_SECTION.id || request.sort == FeedSort.TRENDING -> "/trending/"
            section == MOST_VIEWED_SECTION.id || request.sort == FeedSort.VIEWS -> "/most-viewed/"
            section.isBlank() || section == LATEST_SECTION.id -> "/latest/"
            else -> null
        }
    }

    private fun pageSuffix(page: Int, separator: String): String = if (page > 1) "${separator}page=$page" else ""

    internal fun feedTitle(request: FeedRequest): String {
        val query = request.query?.trim().orEmpty()
        if (query.isNotEmpty()) {
            return if (request.scope == SearchScope.TAG) "标签：$query" else "搜索：$query"
        }
        return when {
            request.section == TRENDING_SECTION.id || request.sort == FeedSort.TRENDING -> TRENDING_SECTION.title
            request.section == MOST_VIEWED_SECTION.id || request.sort == FeedSort.VIEWS -> MOST_VIEWED_SECTION.title
            else -> LATEST_SECTION.title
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
        internal const val BASE_URL = CoserTvParsers.BASE_URL

        internal val LATEST_SECTION = SiteSectionSpec("latest", "最新更新", mediaKind = MediaKind.VIDEO)
        internal val TRENDING_SECTION = SiteSectionSpec(
            "trending",
            "本周热门",
            defaultSort = FeedSort.TRENDING,
            mediaKind = MediaKind.VIDEO,
        )
        internal val MOST_VIEWED_SECTION = SiteSectionSpec(
            "most-viewed",
            "最多观看",
            defaultSort = FeedSort.VIEWS,
            mediaKind = MediaKind.VIDEO,
        )

        val DESCRIPTOR = SiteDescriptor(
            id = SiteId.COSERTV,
            displayName = "Coser.tv",
            shortName = "CoserTV",
            primaryKind = MediaKind.VIDEO,
            supportedKinds = setOf(MediaKind.VIDEO, MediaKind.PHOTO),
            defaultHost = CoserTvParsers.HOST,
            capabilities = setOf(
                SiteCapability.FEED,
                SiteCapability.EXPLORE,
                SiteCapability.SEARCH,
                SiteCapability.TAGS,
                SiteCapability.RELATED,
                SiteCapability.DUAL_MEDIA,
            ),
            feedSorts = listOf(FeedSort.NEWEST, FeedSort.TRENDING, FeedSort.VIEWS),
            sections = listOf(LATEST_SECTION, TRENDING_SECTION, MOST_VIEWED_SECTION),
            searchScopes = listOf(SearchScope.ALL, SearchScope.TAG),
            networkProfile = SiteNetworkProfile(
                userAgent = SiteNetworkProfile.DESKTOP_WINDOWS_UA,
                referer = "$BASE_URL/",
                mediaReferer = "$BASE_URL/",
            ),
        )
    }
}
