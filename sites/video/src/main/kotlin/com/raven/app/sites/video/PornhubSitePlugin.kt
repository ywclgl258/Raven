package com.raven.app.sites.video

import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.model.AdvancedFilterField
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.DirectoryEntry
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.HomeFeed
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.model.VideoStream
import com.raven.app.core.sitespi.DirectorySource
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.VideoSource
import com.raven.app.core.sitespi.suspendRunCatching
import java.util.Locale
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import org.jsoup.Jsoup
import org.jsoup.nodes.Document

/**
 * Pornhub (`www.pornhub.com` / `pornhub.com`) — Dual desktop (`li.pcVideoListItem`)
 * and mobile (`li[data-video-vkey]`) DOM parser with `mediaDefinitions` HLS/MP4 extraction
 * and `/video/get_media` fallback resolution.
 */
class PornhubSitePlugin(
    private val http: HttpClientAdapter,
    private val rateLimitBackoffMs: Long = 1_000L,
) : SitePlugin {

    override val descriptor: SiteDescriptor = DESCRIPTOR

    override val feedSource: FeedSource = object : FeedSource {
        override suspend fun loadHome(language: ComicLanguage): HomeFeed = loadHome(language, emptyList())

        override suspend fun loadHome(
            language: ComicLanguage,
            excludeTags: List<String>,
        ): HomeFeed = coroutineScope {
            val filters = VideoSiteSupport.filtersWithExcludeTags(excludeTags)
            val newestRequest = FeedRequest(
                siteId = SiteId.PORNHUB,
                section = "newest",
                sort = FeedSort.NEWEST,
                advancedFilters = filters,
            )
            val viewedRequest = FeedRequest(
                siteId = SiteId.PORNHUB,
                section = "mostviewed",
                sort = FeedSort.VIEWS,
                advancedFilters = filters,
            )
            val newestDeferred = async { loadFeed(newestRequest) }
            val viewedDeferred = async { suspendRunCatching { loadFeed(viewedRequest) }.getOrNull() }
            val newestPage = newestDeferred.await()
            val viewedPage = viewedDeferred.await()
            VideoSiteSupport.buildHomeFeed(
                siteId = SiteId.PORNHUB,
                primaryTitle = "最新",
                primaryPage = newestPage,
                primarySeeAll = newestRequest,
                rankedTitle = "最多播放",
                rankedPage = viewedPage,
                rankedSeeAll = viewedRequest,
            )
        }

        override suspend fun loadFeed(request: FeedRequest): FeedPage {
            VideoSiteSupport.validateFilters(request.advancedFilters, SiteId.PORNHUB)
            val current = request.page.coerceAtLeast(1)
            if (request.scope == SearchScope.AUTHOR && !request.query.isNullOrBlank()) {
                return loadAuthorFeed(request, current)
            }
            val url = resolveFeedUrl(request)
            val (response, html) = VideoSiteSupport.fetchHtml(
                http = http,
                siteId = SiteId.PORNHUB,
                url = url,
                rateLimitBackoffMs = rateLimitBackoffMs,
            )
            val doc = Jsoup.parse(html, url)
            val items = parseCards(doc, BASE_URL)
            if (items.isEmpty() && !looksEmpty(doc)) {
                throw SiteException.ParseError("Pornhub 未返回可识别的列表，站点可能已改版或要求登录", siteId = SiteId.PORNHUB)
            }
            val filtered = VideoSiteSupport.applyLocalFilters(
                items = items,
                filters = request.advancedFilters,
                filterDuration = true,
                filterRating = true,
                filterExcludeTags = true,
                filterDateRange = true,
            )
            val total = totalPages(doc, current)
            val hasMore = current < total
            return FeedPage(
                items = filtered,
                nextPage = if (hasMore) current + 1 else null,
                hasMore = hasMore,
                totalPages = total,
                title = feedTitle(request),
                fromCache = response.fromCache,
            )
        }

        private suspend fun loadAuthorFeed(request: FeedRequest, current: Int): FeedPage {
            val candidates = resolveAuthorCandidateUrls(request, BASE_URL)
            var fallbackEmptyPage: FeedPage? = null
            for (candidateUrl in candidates) {
                val (response, html) = try {
                    VideoSiteSupport.fetchHtml(
                        http = http,
                        siteId = SiteId.PORNHUB,
                        url = candidateUrl,
                        rateLimitBackoffMs = rateLimitBackoffMs,
                    )
                } catch (_: SiteException.NotFound) {
                    continue
                } catch (net: SiteException.Network) {
                    if (net.message.contains("HTTP 410")) {
                        continue
                    }
                    throw net
                }
                val doc = Jsoup.parse(html, candidateUrl)
                val items = parseCards(doc, BASE_URL)
                val total = totalPages(doc, current)
                val hasMore = current < total
                if (items.isNotEmpty()) {
                    val filtered = VideoSiteSupport.applyLocalFilters(
                        items = items,
                        filters = request.advancedFilters,
                        filterDuration = true,
                        filterRating = true,
                        filterExcludeTags = true,
                        filterDateRange = true,
                    )
                    return FeedPage(
                        items = filtered,
                        nextPage = if (hasMore) current + 1 else null,
                        hasMore = hasMore,
                        totalPages = total,
                        title = feedTitle(request),
                        fromCache = response.fromCache,
                    )
                }
                if (looksEmpty(doc) && fallbackEmptyPage == null) {
                    fallbackEmptyPage = FeedPage(
                        items = emptyList(),
                        nextPage = null,
                        hasMore = false,
                        totalPages = total,
                        title = feedTitle(request),
                        fromCache = response.fromCache,
                    )
                }
            }
            return fallbackEmptyPage
                ?: throw SiteException.ParseError("Pornhub 未返回可识别的列表，站点可能已改版或要求登录", siteId = SiteId.PORNHUB)
        }

        override fun supportedSorts(request: FeedRequest): List<FeedSort> = when {
            !request.query.isNullOrBlank() -> if (request.scope == SearchScope.AUTHOR) {
                listOf(FeedSort.NEWEST)
            } else {
                SEARCH_SORTS
            }
            !request.category.isNullOrBlank() -> descriptor.feedSorts
            request.section == "featured" -> listOf(FeedSort.TRENDING)
            request.section == "mostviewed" -> listOf(FeedSort.VIEWS)
            request.section == "toprated" -> listOf(FeedSort.RATING)
            request.section == "longest" -> listOf(FeedSort.DURATION)
            else -> descriptor.feedSorts
        }
    }

    override val searchSource: SearchSource = object : SearchSource {
        override suspend fun search(request: FeedRequest): FeedPage = feedSource.loadFeed(request)
        override val supportedScopes: Set<SearchScope> = setOf(
            SearchScope.ALL,
            SearchScope.TAG,
            SearchScope.AUTHOR,
        )
        override val supportedFilters: Set<AdvancedFilterField> = descriptor.supportedFilters
        override fun supportedSearchSorts(scope: SearchScope): List<FeedSort> =
            if (scope == SearchScope.AUTHOR) listOf(FeedSort.NEWEST) else SEARCH_SORTS
    }

    override val videoSource: VideoSource = object : VideoSource {
        override suspend fun loadVideoDetail(url: String): VideoDetail {
            val key = extractViewKey(url)
                ?: throw SiteException.ParseError("无法识别 Pornhub 视频地址", siteId = SiteId.PORNHUB)
            val target = "$BASE_URL/view_video.php?viewkey=$key"
            val (_, html) = VideoSiteSupport.fetchHtml(
                http = http,
                siteId = SiteId.PORNHUB,
                url = target,
                rateLimitBackoffMs = rateLimitBackoffMs,
            )
            val doc = Jsoup.parse(html, target)
            val rawStreams = extractStreams(doc)
            val streams = if (rawStreams.isNotEmpty() && rawStreams.all { PornhubParser.isGetMediaEndpoint(it.url) }) {
                resolveGetMediaEndpoints(rawStreams, target).ifEmpty { rawStreams }
            } else {
                rawStreams
            }
            if (streams.isEmpty()) {
                throw SiteException.ParseError("详情页没有播放地址，可能需要登录或站点已改版", siteId = SiteId.PORNHUB)
            }
            return parseDetail(doc, target, BASE_URL, streams)
        }
    }

    private suspend fun resolveGetMediaEndpoints(
        endpoints: List<VideoStream>,
        refererUrl: String,
    ): List<VideoStream> {
        val resolved = mutableListOf<VideoStream>()
        for (ep in endpoints) {
            val parsed = suspendRunCatching {
                val (_, body) = VideoSiteSupport.fetchApiText(
                    http = http,
                    siteId = SiteId.PORNHUB,
                    url = ep.url,
                    headers = mapOf("Referer" to refererUrl),
                    allowCache = false,
                    rateLimitBackoffMs = rateLimitBackoffMs,
                )
                PornhubParser.parseGetMediaJson(body)
            }.getOrNull().orEmpty()
            resolved.addAll(parsed)
        }
        return resolved.distinctBy { it.label }.sortedWith(
            compareByDescending<VideoStream> { it.isHls }
                .thenByDescending { VideoSiteSupport.parseStreamHeight(it.label) },
        )
    }

    override val directorySource: DirectorySource = object : DirectorySource {
        override suspend fun loadDirectory(
            section: String,
            page: Int,
            query: String?,
        ): List<DirectoryEntry> {
            val (path, segment, kind) = when (section) {
                "categories" -> Triple("/categories", "/categories/", SearchScope.ALL)
                "pornstars" -> Triple("/pornstars", "/pornstar/", SearchScope.AUTHOR)
                "channels" -> Triple("/channels", "/channels/", SearchScope.AUTHOR)
                else -> return emptyList()
            }
            val url = if (page > 1) "$BASE_URL$path?page=$page" else "$BASE_URL$path"
            val (_, html) = VideoSiteSupport.fetchHtml(
                http = http,
                siteId = SiteId.PORNHUB,
                url = url,
                rateLimitBackoffMs = rateLimitBackoffMs,
            )
            val doc = Jsoup.parse(html, url)
            val entries = doc.select("a[href*=$segment]").mapNotNull { a ->
                val rawHref = a.attr("href")
                val slug = rawHref.substringAfter(segment).substringBefore('?').substringBefore('#').trimEnd('/')
                if (slug.isBlank() || slug.contains('/')) return@mapNotNull null
                val cardRoot = a.closest("li, div.category-wrapper, div.performerCard, div.channelCard") ?: a.parent()
                val title = HtmlUrlCleaner.cleanText(
                    a.attr("title").ifBlank { a.selectFirst("strong, span.title, .performerCardName")?.text().orEmpty() }
                        .ifBlank { a.text() },
                ).ifBlank { slug }
                val img = a.selectFirst("img") ?: cardRoot?.selectFirst("img")
                val thumbRaw = listOf(
                    img?.attr("data-thumb_url"),
                    img?.attr("data-src"),
                    img?.attr("data-image"),
                    img?.attr("src"),
                ).firstOrNull { !it.isNullOrBlank() && !it.startsWith("data:", ignoreCase = true) }
                val countText = cardRoot?.selectFirst(".videoCount, .videosNumber, .videos, var")?.text()
                DirectoryEntry(
                    siteId = SiteId.PORNHUB,
                    id = slug,
                    title = title,
                    url = VideoSiteSupport.resolveAbsolute(BASE_URL, rawHref),
                    kind = kind,
                    coverUrl = VideoSiteSupport.resolveAbsolute(BASE_URL, thumbRaw),
                    itemCount = VideoSiteSupport.parseCount(countText)?.toInt(),
                )
            }.distinctBy { it.id }.take(400)
            val q = query?.trim().orEmpty()
            return if (q.isEmpty()) {
                entries
            } else {
                entries.filter { it.title.contains(q, ignoreCase = true) || it.id.contains(q, ignoreCase = true) }
            }
        }

        override fun directorySections(): List<SiteSectionSpec> =
            descriptor.sections.filter { it.isDirectory }
    }

    override val linkResolver: LinkResolver = object : LinkResolver {
        override fun canHandle(url: String): Boolean {
            val host = UrlSanitizer.extractHost(url) ?: return false
            return descriptor.matchesHost(host)
        }

        override fun canonicalize(url: String): String? {
            if (!canHandle(url)) return null
            extractViewKey(url)?.let { key -> return "$BASE_URL/view_video.php?viewkey=$key" }
            return UrlSanitizer.normalizeHttpsUrl(url)
        }

        override fun resolve(url: String): ResolvedLink? {
            if (!canHandle(url)) return null
            extractViewKey(url)?.let { key ->
                return ResolvedLink.Video(
                    siteId = SiteId.PORNHUB,
                    id = key,
                    canonicalUrl = "$BASE_URL/view_video.php?viewkey=$key",
                )
            }
            val uri = UrlSanitizer.parseUriOrNull(url) ?: return null
            val page = VideoSiteSupport.queryParam(uri, "page")?.toIntOrNull()?.coerceAtLeast(1) ?: 1
            val rawPath = uri.rawPath.orEmpty()
            if (searchPathRegex.matches(rawPath)) {
                val q = VideoSiteSupport.queryParam(uri, "search")?.takeIf { it.isNotBlank() } ?: return null
                val scope = if (VideoSiteSupport.queryParam(uri, "t").equals("tag", ignoreCase = true)) {
                    SearchScope.TAG
                } else {
                    SearchScope.ALL
                }
                val sort = when (VideoSiteSupport.queryParam(uri, "o")?.lowercase()) {
                    "mr" -> FeedSort.NEWEST
                    "mv" -> FeedSort.VIEWS
                    "tr" -> FeedSort.RATING
                    "lg" -> FeedSort.DURATION
                    else -> FeedSort.RELEVANCE
                }
                return ResolvedLink.Feed(FeedRequest(SiteId.PORNHUB, query = q, scope = scope, sort = sort, page = page))
            }

            val parts = VideoSiteSupport.pathSegments(uri)
            val orderSort = parseOrderSort(VideoSiteSupport.queryParam(uri, "o"))
            return when (val first = parts.firstOrNull()?.lowercase(Locale.ROOT)) {
                "channels" -> {
                    val slug = parts.getOrNull(1)?.takeIf { it.isNotBlank() }
                    if (slug == null) {
                        ResolvedLink.Directory(SiteId.PORNHUB, "channels", "$BASE_URL/channels")
                    } else {
                        ResolvedLink.Feed(
                            FeedRequest(
                                siteId = SiteId.PORNHUB,
                                section = first,
                                query = slug,
                                scope = SearchScope.AUTHOR,
                                page = page,
                            ),
                        )
                    }
                }
                "pornstar", "model", "users" -> parts.getOrNull(1)?.takeIf { it.isNotBlank() }?.let { slug ->
                    ResolvedLink.Feed(
                        FeedRequest(
                            siteId = SiteId.PORNHUB,
                            section = first,
                            query = slug,
                            scope = SearchScope.AUTHOR,
                            page = page,
                        ),
                    )
                }
                "pornstars" -> ResolvedLink.Directory(SiteId.PORNHUB, "pornstars", "$BASE_URL/pornstars")
                "categories" -> {
                    val slug = parts.getOrNull(1)?.takeIf { it.isNotBlank() && parts.size == 2 }
                    if (slug == null) {
                        ResolvedLink.Directory(SiteId.PORNHUB, "categories", "$BASE_URL/categories")
                    } else {
                        ResolvedLink.Feed(
                            FeedRequest(
                                siteId = SiteId.PORNHUB,
                                category = slug,
                                sort = orderSort,
                                page = page,
                            ),
                        )
                    }
                }
                "video" -> {
                    val cat = VideoSiteSupport.queryParam(uri, "c")?.takeIf { it.isNotBlank() }
                    if (cat != null) {
                        ResolvedLink.Feed(
                            FeedRequest(
                                siteId = SiteId.PORNHUB,
                                category = cat,
                                sort = orderSort,
                                page = page,
                            ),
                        )
                    } else {
                        val order = VideoSiteSupport.queryParam(uri, "o")?.lowercase()
                        val (section, sort) = when (order) {
                            "ht" -> "featured" to FeedSort.TRENDING
                            "mv" -> "mostviewed" to FeedSort.VIEWS
                            "tr" -> "toprated" to FeedSort.RATING
                            "lg" -> "longest" to FeedSort.DURATION
                            else -> "newest" to FeedSort.NEWEST
                        }
                        ResolvedLink.Feed(FeedRequest(SiteId.PORNHUB, section = section, sort = sort, page = page))
                    }
                }
                else -> null
            }
        }
    }

    companion object {
        const val BASE_URL: String = "https://www.pornhub.com"
        private val searchPathRegex = Regex("^/video/search/?$", RegexOption.IGNORE_CASE)
        private val viewKeyRegex = Regex("^[0-9a-z]{8,24}$", RegexOption.IGNORE_CASE)
        private val slugCleanupRegex = Regex("[^a-z0-9_-]+")

        val SEARCH_SORTS: List<FeedSort> = listOf(
            FeedSort.RELEVANCE,
            FeedSort.NEWEST,
            FeedSort.VIEWS,
            FeedSort.RATING,
            FeedSort.DURATION,
        )

        val DESCRIPTOR: SiteDescriptor = SiteDescriptor(
            id = SiteId.PORNHUB,
            displayName = "Pornhub",
            shortName = "Pornhub",
            primaryKind = MediaKind.VIDEO,
            supportedKinds = setOf(MediaKind.VIDEO),
            defaultHost = "www.pornhub.com",
            mirrorHosts = listOf("pornhub.com"),
            capabilities = setOf(
                SiteCapability.FEED,
                SiteCapability.EXPLORE,
                SiteCapability.SEARCH,
                SiteCapability.ADVANCED_SEARCH,
                SiteCapability.DIRECTORY,
                SiteCapability.TAGS,
                SiteCapability.AUTHORS,
                SiteCapability.COMMENTS,
                SiteCapability.RELATED,
                SiteCapability.STREAM_QUALITIES,
            ),
            feedSorts = listOf(FeedSort.NEWEST, FeedSort.TRENDING, FeedSort.VIEWS, FeedSort.RATING, FeedSort.DURATION),
            sections = listOf(
                SiteSectionSpec("newest", "最新", "刚发布的视频", defaultSort = FeedSort.NEWEST),
                SiteSectionSpec("featured", "热门精选", defaultSort = FeedSort.TRENDING),
                SiteSectionSpec("mostviewed", "最多播放", defaultSort = FeedSort.VIEWS),
                SiteSectionSpec("toprated", "评分最高", defaultSort = FeedSort.RATING),
                SiteSectionSpec("longest", "最长时长", defaultSort = FeedSort.DURATION),
                SiteSectionSpec("categories", "分类索引", isDirectory = true),
                SiteSectionSpec("pornstars", "演员列表", isDirectory = true),
                SiteSectionSpec("channels", "频道列表", isDirectory = true),
            ),
            searchScopes = listOf(SearchScope.ALL, SearchScope.TAG, SearchScope.AUTHOR),
            supportedFilters = setOf(
                AdvancedFilterField.DURATION,
                AdvancedFilterField.RATING,
            ),
            networkProfile = SiteNetworkProfile(
                userAgent = SiteNetworkProfile.DEFAULT_MOBILE_UA,
                referer = "$BASE_URL/",
                mediaReferer = "$BASE_URL/",
                mediaDomains = setOf("phncdn.com"),
            ),
        )

        fun resolveFeedUrl(request: FeedRequest, baseUrl: String = BASE_URL): String {
            val base = baseUrl.trimEnd('/')
            val page = request.page.coerceAtLeast(1)
            val ampPage = if (page > 1) "&page=$page" else ""
            val qPage = if (page > 1) "?page=$page" else ""

            val query = request.query?.trim().orEmpty()
            val category = request.category?.trim().orEmpty()
            val section = request.section?.trim().orEmpty()

            if (query.isNotEmpty()) {
                val searchOrder = when (request.sort) {
                    FeedSort.NEWEST -> "&o=mr"
                    FeedSort.VIEWS, FeedSort.POPULAR -> "&o=mv"
                    FeedSort.RATING, FeedSort.LIKES -> "&o=tr"
                    FeedSort.DURATION -> "&o=lg"
                    else -> ""
                }
                val durationParams = buildSearchDurationParams(
                    minMinutes = request.advancedFilters.minDurationMinutes,
                    maxMinutes = request.advancedFilters.maxDurationMinutes,
                )
                return when (request.scope) {
                    SearchScope.TAG -> "$base/video/search?search=${HtmlUrlCleaner.encodeQueryParam(query)}&t=tag$searchOrder$durationParams$ampPage"
                    SearchScope.AUTHOR -> resolveAuthorCandidateUrls(request, base).first()
                    SearchScope.ALL, SearchScope.CHARACTER -> "$base/video/search?search=${HtmlUrlCleaner.encodeQueryParam(query)}$searchOrder$durationParams$ampPage"
                }
            }
            if (category.isNotEmpty()) {
                val categoryOrder = sortToOrderCode(request.sort)
                return if (category.all(Char::isDigit)) {
                    val orderPart = if (categoryOrder != null) "&o=$categoryOrder" else ""
                    "$base/video?c=$category$orderPart$ampPage"
                } else {
                    val encodedCat = HtmlUrlCleaner.encodePathSegment(category)
                    if (categoryOrder != null) {
                        "$base/categories/$encodedCat?o=$categoryOrder$ampPage"
                    } else {
                        "$base/categories/$encodedCat$qPage"
                    }
                }
            }
            val order = when {
                section == "featured" -> "ht"
                section == "mostviewed" -> "mv"
                section == "toprated" -> "tr"
                section == "longest" -> "lg"
                request.sort == FeedSort.TRENDING -> "ht"
                request.sort == FeedSort.VIEWS || request.sort == FeedSort.POPULAR -> "mv"
                request.sort == FeedSort.RATING || request.sort == FeedSort.LIKES -> "tr"
                request.sort == FeedSort.DURATION -> "lg"
                else -> "cm"
            }
            return "$base/video?o=$order$ampPage"
        }

        private fun buildSearchDurationParams(minMinutes: Int?, maxMinutes: Int?): String = buildString {
            val minBucket = when {
                minMinutes == null || minMinutes < 10 -> null
                minMinutes >= 30 -> 30
                minMinutes >= 20 -> 20
                else -> 10
            }
            val maxBucket = when {
                maxMinutes == null || maxMinutes <= 0 || maxMinutes > 30 -> null
                maxMinutes <= 10 -> 10
                maxMinutes <= 20 -> 20
                else -> 30
            }
            if (minBucket != null) append("&min_duration=").append(minBucket)
            if (maxBucket != null && (minBucket == null || maxBucket >= minBucket)) {
                append("&max_duration=").append(maxBucket)
            }
        }

        private fun sortToOrderCode(sort: FeedSort): String? = when (sort) {
            FeedSort.TRENDING -> "ht"
            FeedSort.VIEWS, FeedSort.POPULAR -> "mv"
            FeedSort.RATING, FeedSort.LIKES -> "tr"
            FeedSort.DURATION -> "lg"
            else -> null
        }

        private fun parseOrderSort(raw: String?): FeedSort = when (raw?.lowercase()) {
            "ht" -> FeedSort.TRENDING
            "mv" -> FeedSort.VIEWS
            "tr" -> FeedSort.RATING
            "lg" -> FeedSort.DURATION
            "cm", "mr" -> FeedSort.NEWEST
            else -> FeedSort.DEFAULT
        }

        fun resolveAuthorCandidateUrls(
            request: FeedRequest,
            baseUrl: String = BASE_URL,
        ): List<String> {
            val base = baseUrl.trimEnd('/')
            val query = request.query?.trim().orEmpty()
            val page = request.page.coerceAtLeast(1)
            val qPage = if (page > 1) "?page=$page" else ""
            val primarySlug = slugify(query)
            if (primarySlug.isEmpty()) return listOf("$base/pornstars$qPage")
            val slugVariants = buildList {
                add(primarySlug)
                if ('_' in primarySlug) {
                    val dashed = primarySlug.replace('_', '-')
                    if (dashed.isNotEmpty() && dashed !in this) add(dashed)
                }
            }
            val section = request.section?.trim()?.lowercase(Locale.ROOT).orEmpty()
            val typeOrder = when (section) {
                "model" -> listOf("model", "pornstar")
                "pornstar" -> listOf("pornstar", "model")
                "channels" -> listOf("channels")
                "users" -> listOf("users")
                else -> listOf("model", "pornstar", "channels", "users")
            }
            return buildList {
                for (slug in slugVariants) {
                    for (type in typeOrder) {
                        add("$base/$type/$slug/videos$qPage")
                    }
                    for (type in typeOrder) {
                        add("$base/$type/$slug$qPage")
                    }
                }
            }.distinct()
        }

        private fun slugify(raw: String): String =
            raw.trim().lowercase(Locale.ROOT).replace(slugCleanupRegex, "-").trim('-')

        fun feedTitle(request: FeedRequest): String {
            val query = request.query?.trim().orEmpty()
            if (query.isNotEmpty()) {
                return when (request.scope) {
                    SearchScope.TAG -> "标签 · $query"
                    SearchScope.AUTHOR -> "演员 · $query"
                    else -> query
                }
            }
            if (!request.category.isNullOrBlank()) return "分类"
            val sec = request.section?.trim().orEmpty()
            return DESCRIPTOR.sections.firstOrNull { it.id == sec }?.title ?: when (request.sort) {
                FeedSort.TRENDING -> "热门精选"
                FeedSort.VIEWS, FeedSort.POPULAR -> "最多播放"
                FeedSort.RATING, FeedSort.LIKES -> "评分最高"
                FeedSort.DURATION -> "最长时长"
                else -> "最新"
            }
        }

        fun extractViewKey(raw: String): String? {
            if (raw.isBlank()) return null
            val uri = UrlSanitizer.parseUriOrNull(raw.trim()) ?: return null
            val host = uri.host?.lowercase(Locale.ROOT) ?: return null
            if (!DESCRIPTOR.matchesHost(host)) return null
            val queryKey = VideoSiteSupport.queryParam(uri, "viewkey")
            val candidate = queryKey ?: run {
                val segments = VideoSiteSupport.pathSegments(uri)
                if (segments.size >= 2 && segments[0].equals("embed", ignoreCase = true)) {
                    segments[1]
                } else {
                    null
                }
            }
            return candidate?.takeIf { viewKeyRegex.matches(it) }
        }

        fun parseCards(doc: Document, baseUrl: String = BASE_URL): List<MediaItem> =
            PornhubParser.parseCards(doc, baseUrl)

        fun extractStreams(doc: Document): List<VideoStream> =
            PornhubParser.extractStreams(doc)

        fun parseDetail(
            doc: Document,
            canonicalUrl: String,
            baseUrl: String,
            streams: List<VideoStream>,
        ): VideoDetail = PornhubParser.parseDetail(doc, canonicalUrl, baseUrl, streams)

        fun totalPages(doc: Document, currentPage: Int): Int =
            PornhubParser.totalPages(doc, currentPage)

        fun looksEmpty(doc: Document): Boolean =
            PornhubParser.looksEmpty(doc)
    }
}
