package com.raven.app.sites.comic

import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.common.SearchQueryProfile
import com.raven.app.core.common.SearchScriptHint
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSection
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.HomeFeed
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.GallerySource
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.progressiveHomeFeed
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.last

internal fun nhentaiFeedSource(plugin: NhentaiSitePlugin): FeedSource = object : FeedSource {
    override suspend fun loadHome(language: ComicLanguage): HomeFeed = homeUpdates(language).last()

    override fun homeUpdates(
        language: ComicLanguage,
        mediaKind: com.raven.app.core.model.MediaKind?,
    ): Flow<HomeFeed> = progressiveHomeFeed(
        concurrent = true,
        loadPrimary = {
            loadFeed(FeedRequest(siteId = SiteId.NHENTAI, section = "latest", language = language, page = 1))
        },
        loadSecondary = {
            runCatching {
                loadFeed(
                    FeedRequest(
                        siteId = SiteId.NHENTAI,
                        section = "popular",
                        sort = FeedSort.TRENDING,
                        language = language,
                        page = 1,
                    ),
                )
            }.onFailure { if (it is CancellationException) throw it }.getOrNull()
        },
        assemble = { page, popular ->
            val sections = buildList {
                if (popular != null && popular.items.isNotEmpty()) {
                    add(
                        FeedSection(
                            id = "popular",
                            title = "今日热门",
                            items = popular.items,
                            seeAllRequest = FeedRequest(
                                siteId = SiteId.NHENTAI,
                                section = "popular",
                                sort = FeedSort.TRENDING,
                                language = language,
                            ),
                            isRanked = true,
                        ),
                    )
                }
            }
            HomeFeed(
                siteId = SiteId.NHENTAI,
                heroItems = popular?.items?.take(6).orEmpty(),
                sections = sections,
                primaryFeedPage = page,
            )
        },
    )

    override suspend fun loadFeed(request: FeedRequest): FeedPage = plugin.executeFeed(request)

    override fun supportedSorts(request: FeedRequest): List<FeedSort> = when {
        plugin.isPopularSection(request) || plugin.isPopularWeekSection(request) -> listOf(FeedSort.POPULAR)
        else -> listOf(FeedSort.NEWEST, FeedSort.POPULAR, FeedSort.TRENDING)
    }
}

internal fun nhentaiSearchSource(plugin: NhentaiSitePlugin): SearchSource = object : SearchSource {
    override val searchQueryProfile = SearchQueryProfile(enabled = true, scriptHint = SearchScriptHint.ENGLISH_DOMINANT)
    override suspend fun search(request: FeedRequest): FeedPage {
        val excludeTags = if (supportsExcludeTags(request.scope)) request.advancedFilters.excludeTags else emptyList()
        return plugin.executeFeed(request, excludeTags)
    }

    override val supportedScopes: Set<SearchScope> = setOf(
        SearchScope.ALL,
        SearchScope.TAG,
        SearchScope.AUTHOR,
        SearchScope.CHARACTER,
    )

    override val supportedFilters: Set<com.raven.app.core.model.AdvancedFilterField> = NhentaiSitePlugin.SUPPORTED_FILTERS

    override val supportsExcludeTags: Boolean = true

    override fun supportedSearchSorts(scope: SearchScope): List<FeedSort> =
        listOf(FeedSort.NEWEST, FeedSort.POPULAR, FeedSort.TRENDING)
}

internal fun nhentaiGallerySource(plugin: NhentaiSitePlugin): GallerySource = object : GallerySource {
    override suspend fun loadGalleryDetail(url: String): GalleryDetail = coroutineScope {
        val id = plugin.extractGalleryId(url) ?: plugin.extractPageIdentity(url)?.first
            ?: throw SiteException.ParseError("无法识别 nhentai 画廊地址：$url", siteId = SiteId.NHENTAI)
        val infoDeferred = async { plugin.fetchGalleryInfo(id, forceRefresh = false) }
        val cdnDeferred = async { plugin.fetchCdn(forceRefresh = false) }
        val relatedRawDeferred = async { plugin.fetchRelatedJsonOrNull(id) }
        val info = infoDeferred.await()
        val cdn = cdnDeferred.await()
        val detail = plugin.parseGalleryDetail(info, cdn)
        val related = plugin.parseRelatedGalleries(id, relatedRawDeferred.await(), cdn)
        if (related.isNotEmpty()) detail.copy(related = related) else detail
    }

    override suspend fun loadGalleryPage(
        detail: GalleryDetail,
        pageIndex: Int,
        forceReload: Boolean,
    ): GalleryPage {
        if (pageIndex !in 1..detail.pageCount) {
            throw SiteException.NotFound("页码超出范围：$pageIndex / ${detail.pageCount}", siteId = SiteId.NHENTAI)
        }
        if (!forceReload) {
            detail.pages.firstOrNull { it.index == pageIndex && it.imageUrl.isNotBlank() }?.let { return it }
        }
        val pageUrl = "${plugin.descriptor.baseUrl}/g/${detail.item.id}/$pageIndex/"
        return resolvePageImage(pageUrl = pageUrl, preferOriginal = false, forceReload = forceReload)
    }

    override suspend fun resolvePageImage(
        pageUrl: String,
        preferOriginal: Boolean,
        forceReload: Boolean,
    ): GalleryPage {
        val (id, page) = plugin.extractPageIdentity(pageUrl)
            ?: throw SiteException.ParseError("无法识别 nhentai 页码：$pageUrl", siteId = SiteId.NHENTAI)
        val parsedUrl = ComicUrl.parse(pageUrl)
        val cdnOffset = parsedUrl?.queryParameter("cdn")?.toIntOrNull()?.coerceAtLeast(0) ?: 0
        // Page retries rotate among the cached CDN servers; re-fetching gallery/CDN JSON here would
        // multiply API calls exactly while the upstream is already throttling image traffic.
        val info = plugin.fetchGalleryInfo(id, forceRefresh = false)
        val cdn = plugin.fetchCdn(forceRefresh = false)
        return plugin.parsePageImage(info, page, cdn, cdnOffset)
    }

    override fun reloadUrlOnError(cause: SiteException, page: GalleryPage): String? {
        if (cause is SiteException.NotFound || cause is SiteException.AuthRequired) return null
        if (cause is SiteException.Forbidden && cause.isChallenge) return null
        val parsed = ComicUrl.parseStrictHttps(page.pageUrl) ?: return null
        if (!plugin.descriptor.matchesHost(parsed.host)) return null
        val currentOffset = parsed.queryParameter("cdn")?.toIntOrNull() ?: 0
        val nextOffset = currentOffset + 1
        if (nextOffset > NhentaiSitePlugin.MAX_CDN_ROTATION_ATTEMPTS) return null
        return parsed
            .setQueryParameter("cdn", nextOffset.toString())
            .setQueryParameter("reload", "1")
            .toString()
    }
}

internal fun nhentaiLinkResolver(plugin: NhentaiSitePlugin): LinkResolver = object : LinkResolver {
    override fun canHandle(url: String): Boolean {
        val parsed = ComicUrl.parse(url) ?: return false
        return plugin.descriptor.matchesHost(parsed.host)
    }

    override fun canonicalize(url: String): String? {
        val parsed = ComicUrl.parse(url)?.takeIf { plugin.descriptor.matchesHost(it.host) } ?: return null
        NhentaiSitePlugin.GALLERY_PATH_REGEX.matchEntire(parsed.encodedPath)?.let { m ->
            return "${plugin.descriptor.baseUrl}/g/${m.groupValues[1]}/"
        }
        NhentaiSitePlugin.PAGE_PATH_REGEX.matchEntire(parsed.encodedPath)?.let { m ->
            val page = m.groupValues[2].toIntOrNull()?.takeIf { it > 0 } ?: return null
            return "${plugin.descriptor.baseUrl}/g/${m.groupValues[1]}/$page/"
        }
        return ComicUrl.parseStrictHttps("${plugin.descriptor.baseUrl}${parsed.encodedPath}")
            ?.withQuery(parsed.queryParams)
            ?.withFragment(null)
            ?.toString()
    }

    override fun resolve(url: String): ResolvedLink? {
        val parsed = ComicUrl.parse(url)?.takeIf { plugin.descriptor.matchesHost(it.host) } ?: return null
        NhentaiSitePlugin.GALLERY_PATH_REGEX.matchEntire(parsed.encodedPath)?.let { m ->
            val id = m.groupValues[1]
            return ResolvedLink.Gallery(
                siteId = SiteId.NHENTAI,
                id = id,
                canonicalUrl = "${plugin.descriptor.baseUrl}/g/$id/",
            )
        }
        NhentaiSitePlugin.PAGE_PATH_REGEX.matchEntire(parsed.encodedPath)?.let { m ->
            val id = m.groupValues[1]
            val page = m.groupValues[2].toIntOrNull()?.takeIf { it > 0 } ?: return null
            return ResolvedLink.Gallery(
                siteId = SiteId.NHENTAI,
                id = id,
                canonicalUrl = "${plugin.descriptor.baseUrl}/g/$id/$page/",
                pageIndex = page,
            )
        }
        parsed.queryParameter("q")?.takeIf { it.isNotBlank() }?.let { q ->
            return ResolvedLink.Feed(
                FeedRequest(siteId = SiteId.NHENTAI, query = q, scope = nhentaiQueryScope(q)),
            )
        }
        val segments = parsed.pathSegments
        if (segments.size == 2 && segments[0] in NhentaiSitePlugin.LINK_FACET_TYPES) {
            val type = segments[0]
            val decoded = segments[1].replace('-', ' ').trim()
            if (decoded.isEmpty()) return null
            return when (type) {
                "artist" -> ResolvedLink.Feed(
                    FeedRequest(siteId = SiteId.NHENTAI, query = decoded, scope = SearchScope.AUTHOR),
                )
                "category" -> ResolvedLink.Feed(
                    FeedRequest(siteId = SiteId.NHENTAI, category = segments[1].lowercase()),
                )
                else -> ResolvedLink.Feed(
                    FeedRequest(
                        siteId = SiteId.NHENTAI,
                        query = "$type:\"$decoded\"",
                        scope = if (type == "character") SearchScope.CHARACTER else SearchScope.TAG,
                    ),
                )
            }
        }
        return null
    }
}

/** Infers the search scope from a single nhentai `q=` filter; compound searches stay unrestricted. */
internal fun nhentaiQueryScope(query: String): SearchScope {
    val trimmed = query.trim()
    val colon = trimmed.indexOf(':')
    if (colon <= 0) return SearchScope.ALL
    val ns = trimmed.substring(0, colon).trim().lowercase()
    val value = trimmed.substring(colon + 1).trim()
    if (!isSingleNhentaiFilterValue(value)) return SearchScope.ALL
    return when (ns) {
        "character" -> SearchScope.CHARACTER
        "artist" -> SearchScope.AUTHOR
        "tag", "parody", "group", "language", "category" -> SearchScope.TAG
        else -> SearchScope.ALL
    }
}

private fun isSingleNhentaiFilterValue(value: String): Boolean {
    if (value.isEmpty()) return false
    val quoted = value.startsWith('"') || value.endsWith('"')
    if (!quoted) return value.none { it.isWhitespace() || it == '"' }
    if (value.length < 3 || !value.startsWith('"') || !value.endsWith('"')) return false
    val inner = value.substring(1, value.length - 1)
    return inner.isNotBlank() && '"' !in inner
}

private fun NhentaiSitePlugin.extractGalleryId(raw: String): String? {
    val parsed = ComicUrl.parseStrictHttps(raw)?.takeIf { descriptor.matchesHost(it.host) } ?: return null
    return NhentaiSitePlugin.GALLERY_PATH_REGEX.matchEntire(parsed.encodedPath)?.groupValues?.get(1)
}

private fun NhentaiSitePlugin.extractPageIdentity(raw: String): Pair<String, Int>? {
    val parsed = ComicUrl.parseStrictHttps(raw)?.takeIf { descriptor.matchesHost(it.host) } ?: return null
    val match = NhentaiSitePlugin.PAGE_PATH_REGEX.matchEntire(parsed.encodedPath) ?: return null
    val page = match.groupValues[2].toIntOrNull()?.takeIf { it > 0 } ?: return null
    return match.groupValues[1] to page
}
