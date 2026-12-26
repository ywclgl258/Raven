package com.raven.app.sites.gallery

import com.raven.app.core.common.SearchQueryProfile
import com.raven.app.core.common.SearchScriptHint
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
import com.raven.app.core.sitespi.DirectorySource
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.GallerySource
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.SitePageParser
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.pageUriOrNull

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
    override val searchQueryProfile = SearchQueryProfile(enabled = true, scriptHint = SearchScriptHint.ENGLISH_DOMINANT)
    override val directorySource: DirectorySource = PhotoArchiveDirectory(http, descriptor)
    override val feedSource: FeedSource = this
    override suspend fun workFeatures() = slideshowFeatures
    override val gallerySource: GallerySource = CoswivesGallerySource(http, DESCRIPTOR)
    override val searchSource: SearchSource = this
    override val supportedScopes = descriptor.searchScopes.toSet()
    override val linkResolver: LinkResolver = this

    override fun supportedSorts(request: FeedRequest): List<FeedSort> =
        if (isSearchLike(request)) listOf(FeedSort.NEWEST) else descriptor.feedSorts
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
        val source = try {
            fetchGalleryPage(http, DESCRIPTOR, url, parser = SitePageParser(225))
        } catch (error: SiteException.NotFound) {
            if (isSearchLike(normalized)) return FeedPage(items = emptyList(), title = feedTitle(normalized))
            throw error
        }
        if (resolve(source.location) != resolve(url)) {
            throw SiteException.ParseError("CosWives 返回了其他列表或页码", id)
        }
        val (items, totalPages) = CoswivesParsers.listing(source, DESCRIPTOR)
        if (items.isEmpty() && !isSearchLike(normalized)) {
            throw SiteException.ParseError("列表结构不可识别，站点可能已改版", siteId = id)
        }
        val hasMore = totalPages?.let { page < it } ?: false
        return FeedPage(
            items = items,
            nextPage = if (hasMore) page + 1 else null,
            hasMore = hasMore,
            totalPages = totalPages,
            title = feedTitle(normalized),
            fromCache = source.fromCache,
        )
    }

    override suspend fun search(request: FeedRequest): FeedPage {
        if (request.query.isNullOrBlank()) {
            if (request.scope != SearchScope.ALL) {
                throw SiteException.Unsupported("CosWives 分类搜索需要关键词", id)
            }
            return FeedPage(items = emptyList(), title = "CosWives 搜索")
        }
        return loadFeed(request)
    }

    override fun canHandle(url: String): Boolean = resolve(url) != null

    override fun canonicalize(url: String): String? = when (val link = resolve(url)) {
        is ResolvedLink.Gallery -> link.canonicalUrl
        is ResolvedLink.Feed -> resolveFeedUrl(link.request)
        is ResolvedLink.Directory -> "$BASE_URL/${link.section}"
        else -> null
    }

    override fun resolve(url: String): ResolvedLink? {
        val uri = descriptor.pageUriOrNull(url) ?: return null
        CoswivesParsers.postId(url, DESCRIPTOR)?.let { postId ->
            return ResolvedLink.Gallery(id, postId, "$BASE_URL/post/$postId")
        }
        val params = GalleryUrlUtils.queryParameters(uri)
        val page = (params["page"] ?: "1").toIntOrNull()?.takeIf { it > 0 } ?: return null
        val path = uri.rawPath.trim('/')
        if (path in profiles.values && params.keys.all { it == "page" }) {
            return ResolvedLink.Directory(id, path, "$BASE_URL/$path")
        }
        val filters = searchKeys.filterValues { it in params }
        if (filters.size > 1 || (path.isNotEmpty() && filters.isNotEmpty())) return null
        filters.entries.singleOrNull()?.let { (scope, key) ->
            val term = params[key]?.trim()?.takeIf(String::isNotEmpty) ?: return null
            return ResolvedLink.Feed(FeedRequest(id, scope = scope, query = term, page = page))
        }
        val section = when (path) {
            "" -> FeedRequest(id, section = LATEST_SECTION.id, page = page)
            "popular" -> FeedRequest(id, section = POPULAR_SECTION.id, sort = FeedSort.POPULAR, page = page)
            else -> {
                val scope = profiles.entries.find { path.startsWith("${it.value}/") }?.key ?: return null
                val slug = HtmlUrlCleaner.decodePathSegment(path.substringAfter('/'))
                gallerySlug(slug) ?: return null
                FeedRequest(id, scope = scope, query = slug, page = page)
            }
        }
        return ResolvedLink.Feed(section)
    }

    internal fun resolveFeedUrl(request: FeedRequest): String? {
        val page = request.page.coerceAtLeast(1)
        val query = request.query?.trim().orEmpty()
        val section = request.section?.trim().orEmpty()
        if (!request.category.isNullOrBlank()) return null
        if (request.sort != FeedSort.DEFAULT && request.sort !in descriptor.feedSorts) return null
        request.rustGalleryUrl(205, BASE_URL, section)?.let { return it }
        val pageParam = if (page > 1) "?page=$page" else ""
        profiles[request.scope]?.let { path ->
            return "$BASE_URL/$path/${archiveSlug(query) ?: return null}$pageParam"
        }
        val param = searchKeys[request.scope] ?: return null
        if (query.isNotEmpty()) {
            val encoded = HtmlUrlCleaner.encodeQueryParam(query)
            return "$BASE_URL/?$param=$encoded" + if (page > 1) "&page=$page" else ""
        }
        if (request.scope != SearchScope.ALL) return null
        return when {
            section == POPULAR_SECTION.id || request.sort == FeedSort.POPULAR ->
                "$BASE_URL/popular$pageParam"
            section.isBlank() || section == LATEST_SECTION.id ->
                "$BASE_URL/$pageParam"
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

    companion object {
        private val profiles = mapOf(SearchScope.AUTHOR to "cosplayer", SearchScope.CHARACTER to "character")
        private val searchKeys = mapOf(SearchScope.ALL to "q", SearchScope.TAG to "tag")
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
                SiteCapability.DIRECTORY,
                SiteCapability.TAGS, SiteCapability.RELATED,
                SiteCapability.AUTHORS,
                SiteCapability.CHARACTERS,
            ),
            feedSorts = listOf(FeedSort.NEWEST, FeedSort.POPULAR),
            sections = listOf(
                LATEST_SECTION, POPULAR_SECTION,
                SiteSectionSpec("cosplayer", "Coser 目录", isDirectory = true),
                SiteSectionSpec("character", "角色目录", isDirectory = true),
            ),
            searchScopes = searchKeys.keys.toList() + profiles.keys,
            networkProfile = SiteNetworkProfile(
                userAgent = SiteNetworkProfile.DESKTOP_WINDOWS_UA,
                referer = "$BASE_URL/",
                mediaReferer = "$BASE_URL/",
                mediaDomains = CoswivesParsers.MEDIA_HOSTS,
            ),
        )
    }
}
