package com.raven.app.sites.video

import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.model.AdvancedFilterField
import com.raven.app.core.model.AuthorRef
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
import com.raven.app.core.model.TagRef
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.model.VideoStream
import com.raven.app.core.sitespi.Base62Packer
import com.raven.app.core.sitespi.DirectorySource
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.HostRouter
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.MirrorLeaseRouter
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
import org.jsoup.nodes.Element

/**
 * MissAV (`missav.ws` / `missav.media`) — JAV tube with `.ws` / `.media` mirror failover
 * via [MirrorLeaseRouter] and single-pass [Base62Packer] HLS playlist extraction.
 */
class MissavSitePlugin(
    private val http: HttpClientAdapter,
    clockMs: () -> Long = System::currentTimeMillis,
    private val rateLimitBackoffMs: Long = 1_000L,
) : SitePlugin {

    override val descriptor: SiteDescriptor = DESCRIPTOR

    override val hostRouter: HostRouter = MirrorLeaseRouter(
        hosts = descriptor.allHosts,
        clockMs = clockMs,
    )

    override val feedSource: FeedSource = object : FeedSource {
        override suspend fun loadHome(language: ComicLanguage): HomeFeed = loadHome(language, emptyList())

        override suspend fun loadHome(
            language: ComicLanguage,
            excludeTags: List<String>,
        ): HomeFeed = coroutineScope {
            val filters = VideoSiteSupport.filtersWithExcludeTags(excludeTags)
            val newRequest = FeedRequest(
                siteId = SiteId.MISSAV,
                section = "new",
                sort = FeedSort.NEWEST,
                advancedFilters = filters,
            )
            val popularRequest = FeedRequest(
                siteId = SiteId.MISSAV,
                section = "popular",
                sort = FeedSort.POPULAR,
                advancedFilters = filters,
            )
            val newDeferred = async { loadFeed(newRequest) }
            val popularDeferred = async { suspendRunCatching { loadFeed(popularRequest) }.getOrNull() }
            val newPage = newDeferred.await()
            val popularPage = popularDeferred.await()
            VideoSiteSupport.buildHomeFeed(
                siteId = SiteId.MISSAV,
                primaryTitle = "最近更新",
                primaryPage = newPage,
                primarySeeAll = newRequest,
                rankedTitle = "人气排行",
                rankedPage = popularPage,
                rankedSeeAll = popularRequest,
            )
        }

        override suspend fun loadFeed(request: FeedRequest): FeedPage {
            VideoSiteSupport.validateFilters(request.advancedFilters, SiteId.MISSAV)
            val url = resolveFeedUrl(request)
            val (response, html) = VideoSiteSupport.fetchHtmlWithMirror(
                http = http,
                router = hostRouter,
                siteId = SiteId.MISSAV,
                url = url,
                rateLimitBackoffMs = rateLimitBackoffMs,
            )
            val assetOrigin = VideoSiteSupport.hostOrigin(response.finalUrl, BASE_URL)
            val doc = Jsoup.parse(html, assetOrigin)
            val items = parseCards(doc, assetOrigin, hostRouter.candidateHosts())
            if (items.isEmpty() && !looksEmpty(doc)) {
                throw SiteException.ParseError("MissAV 未返回可识别的列表，站点可能已改版", siteId = SiteId.MISSAV)
            }
            val filtered = VideoSiteSupport.applyLocalFilters(
                items = items,
                filters = request.advancedFilters,
                filterDuration = true,
                filterRating = false,
                filterExcludeTags = true,
                filterDateRange = true,
            )
            val current = request.page.coerceAtLeast(1)
            val total = lastPage(doc)?.coerceAtLeast(current) ?: current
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

        override fun supportedSorts(request: FeedRequest): List<FeedSort> = when {
            !request.query.isNullOrBlank() -> if (request.scope == SearchScope.ALL) {
                listOf(FeedSort.RELEVANCE, FeedSort.NEWEST, FeedSort.VIEWS, FeedSort.LIKES, FeedSort.POPULAR)
            } else {
                listOf(FeedSort.NEWEST, FeedSort.VIEWS, FeedSort.LIKES, FeedSort.POPULAR)
            }
            !request.category.isNullOrBlank() -> listOf(FeedSort.NEWEST, FeedSort.VIEWS, FeedSort.LIKES, FeedSort.POPULAR)
            request.section in setOf("popular", "today-hot", "weekly-hot", "monthly-hot") -> listOf(FeedSort.POPULAR)
            else -> listOf(FeedSort.NEWEST, FeedSort.VIEWS, FeedSort.LIKES, FeedSort.POPULAR)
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
            if (scope == SearchScope.ALL) {
                listOf(FeedSort.RELEVANCE, FeedSort.NEWEST, FeedSort.VIEWS, FeedSort.LIKES, FeedSort.POPULAR)
            } else {
                listOf(FeedSort.NEWEST, FeedSort.VIEWS, FeedSort.LIKES, FeedSort.POPULAR)
            }
    }

    override val videoSource: VideoSource = object : VideoSource {
        override suspend fun loadVideoDetail(url: String): VideoDetail {
            val canonicalUrl = canonicalVideoUrl(url, mirrors = hostRouter.candidateHosts())
                ?: throw SiteException.ParseError("无法识别 MissAV 作品地址", siteId = SiteId.MISSAV)
            val (response, html) = VideoSiteSupport.fetchHtmlWithMirror(
                http = http,
                router = hostRouter,
                siteId = SiteId.MISSAV,
                url = canonicalUrl,
                rateLimitBackoffMs = rateLimitBackoffMs,
            )
            val assetOrigin = VideoSiteSupport.hostOrigin(response.finalUrl, BASE_URL)
            val doc = Jsoup.parse(html, assetOrigin)
            val (streams, vttUrl) = extractStreamsAndVtt(html, assetOrigin)
            if (streams.isEmpty()) {
                throw SiteException.ParseError("详情页没有播放地址，可能需要登录或站点已改版", siteId = SiteId.MISSAV)
            }
            return parseDetail(doc, canonicalUrl, assetOrigin, streams, vttUrl)
        }
    }

    override val directorySource: DirectorySource = object : DirectorySource {
        override suspend fun loadDirectory(
            section: String,
            page: Int,
            query: String?,
        ): List<DirectoryEntry> {
            val (path, segment, kind) = when (section) {
                "genres" -> Triple("/genres", "/genres/", SearchScope.TAG)
                "actresses" -> Triple("/actresses", "/actresses/", SearchScope.AUTHOR)
                "makers" -> Triple("/makers", "/makers/", SearchScope.ALL)
                else -> return emptyList()
            }
            val url = if (page > 1) "$BASE_URL$path?page=$page" else "$BASE_URL$path"
            val (response, html) = VideoSiteSupport.fetchHtmlWithMirror(
                http = http,
                router = hostRouter,
                siteId = SiteId.MISSAV,
                url = url,
                rateLimitBackoffMs = rateLimitBackoffMs,
            )
            val assetOrigin = VideoSiteSupport.hostOrigin(response.finalUrl, BASE_URL)
            val doc = Jsoup.parse(html, assetOrigin)
            val entries = doc.select("a[href*=$segment]").mapNotNull { a ->
                val rawHref = a.attr("href")
                val rawSlug = rawHref.substringAfter(segment).substringBefore('?').substringBefore('#').trimEnd('/')
                if (rawSlug.isBlank() || rawSlug == "ranking" || rawSlug.contains('/')) return@mapNotNull null
                val slug = HtmlUrlCleaner.decodeUrlComponent(rawSlug)
                val cardRoot = a.closest("div.space-y-2, div.text-center, li") ?: a.parent()
                val title = HtmlUrlCleaner.cleanText(
                    a.selectFirst("h4, h3, span")?.text().orEmpty().ifBlank { a.text() },
                ).ifBlank { slug }
                val img = a.selectFirst("img") ?: cardRoot?.selectFirst("img")
                val thumbRaw = listOf(img?.attr("data-src"), img?.attr("src"))
                    .firstOrNull { !it.isNullOrBlank() && !it.startsWith("data:", ignoreCase = true) }
                val countText = cardRoot?.select("p, span")
                    ?.map { HtmlUrlCleaner.cleanText(it.text()) }
                    ?.firstOrNull { countHintRegex.containsMatchIn(it) }
                DirectoryEntry(
                    siteId = SiteId.MISSAV,
                    id = slug,
                    title = title,
                    url = "$BASE_URL$segment$rawSlug",
                    kind = kind,
                    coverUrl = VideoSiteSupport.resolveAbsolute(assetOrigin, thumbRaw),
                    itemCount = VideoSiteSupport.parseCount(countText)?.toInt(),
                )
            }.distinctBy { it.id }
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
            return descriptor.matchesHost(host) || host in hostRouter.candidateHosts()
        }

        override fun canonicalize(url: String): String? {
            if (!canHandle(url)) return null
            canonicalVideoUrl(url, mirrors = hostRouter.candidateHosts())?.let { return it }
            return UrlSanitizer.normalizeHttpsUrl(url)
        }

        override fun resolve(url: String): ResolvedLink? {
            if (!canHandle(url)) return null
            canonicalVideoUrl(url, mirrors = hostRouter.candidateHosts())?.let { canonical ->
                val code = canonical.substringAfterLast('/')
                return ResolvedLink.Video(SiteId.MISSAV, code, canonical)
            }
            val uri = UrlSanitizer.parseUriOrNull(url) ?: return null
            val rawParts = VideoSiteSupport.pathSegments(uri)
            val withoutMirror = if (rawParts.size > 1 && mirrorSegmentRegex.matches(rawParts.first())) {
                rawParts.drop(1)
            } else {
                rawParts
            }
            val parts = if (withoutMirror.size > 1 && withoutMirror.first().matches(langPrefixRegex)) {
                withoutMirror.drop(1)
            } else {
                withoutMirror
            }
            if (parts.isEmpty()) {
                return ResolvedLink.Feed(FeedRequest(SiteId.MISSAV, section = "new"))
            }
            val page = VideoSiteSupport.queryParam(uri, "page")?.toIntOrNull()?.coerceAtLeast(1) ?: 1
            val sort = when (VideoSiteSupport.queryParam(uri, "sort")) {
                "views" -> FeedSort.VIEWS
                "saved" -> FeedSort.LIKES
                "monthly_views", "today_views" -> FeedSort.POPULAR
                "released_at", "published_at" -> FeedSort.NEWEST
                else -> FeedSort.DEFAULT
            }
            return when (parts[0].lowercase()) {
                "search" -> parts.getOrNull(1)?.takeIf { it.isNotBlank() }?.let {
                    ResolvedLink.Feed(
                        FeedRequest(
                            siteId = SiteId.MISSAV,
                            query = it,
                            scope = SearchScope.ALL,
                            sort = if (sort == FeedSort.DEFAULT) FeedSort.RELEVANCE else sort,
                            page = page,
                        ),
                    )
                }
                "genres" -> {
                    val slug = parts.getOrNull(1)?.takeIf { it.isNotBlank() }
                    if (slug == null) {
                        ResolvedLink.Directory(SiteId.MISSAV, "genres", "$BASE_URL/genres")
                    } else {
                        ResolvedLink.Feed(
                            FeedRequest(
                                siteId = SiteId.MISSAV,
                                query = slug,
                                scope = SearchScope.TAG,
                                sort = if (sort == FeedSort.DEFAULT) FeedSort.NEWEST else sort,
                                page = page,
                            ),
                        )
                    }
                }
                "actresses" -> {
                    val slug = parts.getOrNull(1)?.takeIf { it.isNotBlank() && it != "ranking" }
                    if (slug == null) {
                        ResolvedLink.Directory(SiteId.MISSAV, "actresses", "$BASE_URL/actresses")
                    } else {
                        ResolvedLink.Feed(
                            FeedRequest(
                                siteId = SiteId.MISSAV,
                                query = slug,
                                scope = SearchScope.AUTHOR,
                                sort = if (sort == FeedSort.DEFAULT) FeedSort.NEWEST else sort,
                                page = page,
                            ),
                        )
                    }
                }
                "makers" -> {
                    val slug = parts.getOrNull(1)?.takeIf { it.isNotBlank() }
                    if (slug == null) {
                        ResolvedLink.Directory(SiteId.MISSAV, "makers", "$BASE_URL/makers")
                    } else {
                        ResolvedLink.Feed(
                            FeedRequest(
                                siteId = SiteId.MISSAV,
                                category = "makers/$slug",
                                sort = if (sort == FeedSort.DEFAULT) FeedSort.NEWEST else sort,
                                page = page,
                            ),
                        )
                    }
                }
                "series", "labels", "tags" -> {
                    val slug = parts.getOrNull(1)?.takeIf { it.isNotBlank() } ?: return null
                    ResolvedLink.Feed(
                        FeedRequest(
                            siteId = SiteId.MISSAV,
                            category = "${parts[0].lowercase()}/$slug",
                            sort = if (sort == FeedSort.DEFAULT) FeedSort.NEWEST else sort,
                            page = page,
                        ),
                    )
                }
                "uncensored-leak", "chinese-subtitle" -> ResolvedLink.Feed(
                    FeedRequest(
                        siteId = SiteId.MISSAV,
                        category = parts[0].lowercase(),
                        sort = if (sort == FeedSort.DEFAULT) FeedSort.NEWEST else sort,
                        page = page,
                    ),
                )
                "today-hot", "weekly-hot", "monthly-hot" -> ResolvedLink.Feed(
                    FeedRequest(
                        siteId = SiteId.MISSAV,
                        section = parts[0].lowercase(),
                        sort = FeedSort.POPULAR,
                        page = page,
                    ),
                )
                "new", "release" -> ResolvedLink.Feed(
                    FeedRequest(
                        siteId = SiteId.MISSAV,
                        section = parts[0].lowercase(),
                        sort = if (sort == FeedSort.DEFAULT) FeedSort.NEWEST else sort,
                        page = page,
                    ),
                )
                else -> null
            }
        }
    }

    companion object {
        const val BASE_URL: String = "https://missav.ws"
        private val videoPathRegex = Regex("^/([a-z0-9]+(?:[-_][a-z0-9]+)+)/?$", RegexOption.IGNORE_CASE)
        private val playlistRegex = Regex("""(https?://[^'"\s]+?/[0-9a-f-]{32,36}/playlist\.m3u8)""")
        private val namedSourceRegex = Regex("""source(\d{3,4})\s*=\s*['"](https?://[^'"\s]+\.m3u8[^'"\s]*)['"]""", RegexOption.IGNORE_CASE)
        private val vttUrlRegex = Regex("""(https?://[^'"\s]+\.vtt(?:\?[^'"\s]*)?)""", RegexOption.IGNORE_CASE)
        private val countHintRegex = Regex("""\d[\d,.\s]*(?:部|videos?|影片)?""", RegexOption.IGNORE_CASE)
        private val pageParamRegex = Regex("[?&]page=(\\d+)")
        private val langPrefixRegex = Regex("^[a-z]{2}(?:-[a-z]{2})?$", RegexOption.IGNORE_CASE)
        private val mirrorSegmentRegex = Regex("^dm\\d+$", RegexOption.IGNORE_CASE)
        private val NON_VIDEO_ROOT_SEGMENTS: Set<String> = setOf(
            "search", "genres", "actresses", "new", "release",
            "uncensored-leak", "chinese-subtitle", "makers",
            "today-hot", "weekly-hot", "monthly-hot",
            "series", "labels", "tags",
        )

        val DESCRIPTOR: SiteDescriptor = SiteDescriptor(
            id = SiteId.MISSAV,
            displayName = "MissAV",
            shortName = "MissAV",
            primaryKind = MediaKind.VIDEO,
            supportedKinds = setOf(MediaKind.VIDEO),
            defaultHost = "missav.ws",
            mirrorHosts = listOf("missav.media"),
            capabilities = setOf(
                SiteCapability.FEED,
                SiteCapability.EXPLORE,
                SiteCapability.SEARCH,
                SiteCapability.ADVANCED_SEARCH,
                SiteCapability.DIRECTORY,
                SiteCapability.TAGS,
                SiteCapability.AUTHORS,
                SiteCapability.RELATED,
                SiteCapability.MIRRORS,
                SiteCapability.STREAM_QUALITIES,
            ),
            accessNote = "受限时切换镜像",
            feedSorts = listOf(FeedSort.NEWEST, FeedSort.VIEWS, FeedSort.LIKES, FeedSort.POPULAR),
            sections = listOf(
                SiteSectionSpec("new", "最近更新", "刚上架的作品", defaultSort = FeedSort.NEWEST),
                SiteSectionSpec("release", "新作上市", defaultSort = FeedSort.NEWEST),
                SiteSectionSpec("today-hot", "今日热门", defaultSort = FeedSort.POPULAR),
                SiteSectionSpec("weekly-hot", "本周热门", defaultSort = FeedSort.POPULAR),
                SiteSectionSpec("monthly-hot", "本月热门", defaultSort = FeedSort.POPULAR),
                SiteSectionSpec("uncensored-leak", "无码流出", category = "uncensored-leak"),
                SiteSectionSpec("chinese-subtitle", "中文字幕", category = "chinese-subtitle"),
                SiteSectionSpec("popular", "人气排行", defaultSort = FeedSort.POPULAR),
                SiteSectionSpec("genres", "类型索引", "按题材浏览", isDirectory = true),
                SiteSectionSpec("actresses", "女优列表", isDirectory = true),
                SiteSectionSpec("makers", "片商列表", isDirectory = true),
            ),
            searchScopes = listOf(SearchScope.ALL, SearchScope.TAG, SearchScope.AUTHOR),
            supportedFilters = setOf(AdvancedFilterField.DURATION),
            networkProfile = SiteNetworkProfile(
                userAgent = SiteNetworkProfile.DEFAULT_MOBILE_UA,
                referer = "$BASE_URL/",
                mediaReferer = "$BASE_URL/",
                mediaDomains = setOf("mrstcdn.store", "surrit.com"),
            ),
        )

        fun resolveFeedUrl(request: FeedRequest, baseUrl: String = BASE_URL): String {
            val base = baseUrl.trimEnd('/')
            val page = request.page.coerceAtLeast(1)
            fun paged(url: String): String {
                if (page <= 1) return url
                return if (url.contains('?')) "$url&page=$page" else "$url?page=$page"
            }

            val query = request.query?.trim().orEmpty()
            val category = request.category?.trim().orEmpty()
            val section = request.section?.trim().orEmpty()

            fun withSort(url: String, isSearch: Boolean): String {
                val sortParam = when (request.sort) {
                    FeedSort.NEWEST -> if (isSearch) "released_at" else null
                    FeedSort.VIEWS -> "views"
                    FeedSort.LIKES -> "saved"
                    FeedSort.POPULAR -> if (isSearch) "today_views" else "monthly_views"
                    else -> null
                }
                return if (sortParam != null) "$url?sort=$sortParam" else url
            }

            if (query.isNotEmpty()) {
                val encoded = HtmlUrlCleaner.encodePathSegment(query)
                val targetUrl = when (request.scope) {
                    SearchScope.TAG -> withSort("$base/genres/$encoded", isSearch = false)
                    SearchScope.AUTHOR -> withSort("$base/actresses/$encoded", isSearch = false)
                    SearchScope.ALL, SearchScope.CHARACTER -> withSort("$base/search/$encoded", isSearch = true)
                }
                return paged(targetUrl)
            }
            if (category.isNotEmpty()) {
                return paged(withSort("$base/${category.trim('/')}", isSearch = false))
            }
            if (section == "popular") {
                return paged("$base/new?sort=monthly_views")
            }
            if (section in setOf("today-hot", "weekly-hot", "monthly-hot")) {
                return paged("$base/$section")
            }

            val path = section.ifBlank { "new" }.trim('/')
            return paged(withSort("$base/$path", isSearch = false))
        }

        fun feedTitle(request: FeedRequest): String {
            val query = request.query?.trim().orEmpty()
            if (query.isNotEmpty()) {
                return when (request.scope) {
                    SearchScope.TAG -> "类型 · $query"
                    SearchScope.AUTHOR -> "女优 · $query"
                    else -> query
                }
            }
            val cat = request.category?.trim().orEmpty()
            if (cat.isNotEmpty()) {
                return DESCRIPTOR.sections.firstOrNull { it.category == cat || it.id == cat }?.title ?: cat
            }
            val sec = request.section?.trim().orEmpty()
            return DESCRIPTOR.sections.firstOrNull { it.id == sec }?.title ?: "最近更新"
        }

        /**
         * Normalizes any MissAV primary/mirror video URL (stripping language prefixes & query params)
         * to `https://missav.ws/<code>`.
         */
        fun canonicalVideoUrl(raw: String, baseUrl: String = BASE_URL, mirrors: List<String> = emptyList()): String? {
            if (raw.isBlank()) return null
            val candidate = if (raw.startsWith("/")) "${baseUrl.trimEnd('/')}$raw" else raw.trim()
            val uri = UrlSanitizer.parseUriOrNull(candidate) ?: return null
            val host = uri.host?.lowercase(Locale.ROOT) ?: return null
            if (!DESCRIPTOR.matchesHost(host) && host !in mirrors) return null
            val segments = VideoSiteSupport.pathSegments(uri).filter { it.isNotBlank() }
            val code = when {
                segments.size == 1 && segments[0].lowercase(Locale.ROOT) !in NON_VIDEO_ROOT_SEGMENTS -> segments[0]
                segments.size == 2 &&
                    (langPrefixRegex.matches(segments[0]) || mirrorSegmentRegex.matches(segments[0])) &&
                    segments[1].lowercase(Locale.ROOT) !in NON_VIDEO_ROOT_SEGMENTS -> segments[1]
                segments.size == 3 &&
                    mirrorSegmentRegex.matches(segments[0]) &&
                    langPrefixRegex.matches(segments[1]) &&
                    segments[2].lowercase(Locale.ROOT) !in NON_VIDEO_ROOT_SEGMENTS -> segments[2]
                else -> return null
            }
            if (!code.any(Char::isDigit) || !videoPathRegex.matches("/$code/")) return null
            return "${baseUrl.trimEnd('/')}/$code"
        }

        fun parseCards(doc: Document, assetOrigin: String = BASE_URL, mirrors: List<String> = emptyList()): List<MediaItem> =
            doc.select("div.thumbnail.group")
                .mapNotNull { parseCard(it, assetOrigin, mirrors) }
                .distinctBy { it.id }

        private fun parseCard(card: Element, assetOrigin: String, mirrors: List<String>): MediaItem? {
            val link = card.selectFirst("a[href]") ?: return null
            val canonical = canonicalVideoUrl(link.attr("href"), mirrors = mirrors) ?: return null
            val id = canonical.substringAfterLast('/')
            if (id.isBlank()) return null
            val title = HtmlUrlCleaner.cleanText(
                card.selectFirst("div.truncate a")?.text().orEmpty()
                    .ifBlank { card.selectFirst("img[alt]")?.attr("alt").orEmpty() },
            )
            if (title.isBlank()) return null
            val img = card.selectFirst("img")
            val thumbRaw = listOf(img?.attr("data-src"), img?.attr("src"))
                .firstOrNull { !it.isNullOrBlank() && !it.startsWith("data:", ignoreCase = true) }
            val previewRaw = card.selectFirst("video[data-src]")?.attr("data-src")
            val durationLabel = HtmlUrlCleaner.cleanText(card.selectFirst("span.absolute")?.text().orEmpty())
            val badge = card.select("a.bg-blue-800, span.bg-blue-800, a.bg-red-800, span.bg-red-800")
                .map { HtmlUrlCleaner.cleanText(it.text()) }
                .firstOrNull { it.isNotBlank() && it != durationLabel }
            return MediaItem(
                siteId = SiteId.MISSAV,
                id = id,
                url = canonical,
                kind = MediaKind.VIDEO,
                title = title,
                coverUrl = VideoSiteSupport.resolveAbsolute(assetOrigin, thumbRaw),
                durationSeconds = VideoSiteSupport.parseDurationSeconds(durationLabel),
                previewUrl = VideoSiteSupport.resolveAbsolute(assetOrigin, previewRaw).ifBlank { null },
                extra = buildMap {
                    if (!badge.isNullOrBlank()) put("badge", badge)
                },
            )
        }

        fun looksEmpty(doc: Document): Boolean {
            if (doc.select("div.thumbnail.group").isNotEmpty()) return false
            val text = doc.text()
            return text.contains("沒有找到", ignoreCase = true) ||
                text.contains("没有找到", ignoreCase = true) ||
                text.contains("No results", ignoreCase = true)
        }

        fun lastPage(doc: Document): Int? =
            doc.select("a[href*=page=]").mapNotNull { a ->
                pageParamRegex.find(a.attr("href"))?.groupValues?.get(1)?.toIntOrNull()
            }.maxOrNull()

        /**
         * Extracts the master HLS playlist URL and optional explicit quality variants / VTT sprites
         * using single-pass [Base62Packer.unpackAll].
         */
        fun extractStreams(html: String): List<VideoStream> =
            extractStreamsAndVtt(html, BASE_URL).first

        fun extractStreamsAndVtt(html: String, assetOrigin: String = BASE_URL): Pair<List<VideoStream>, String?> {
            val unpackedBlocks = Base62Packer.unpackAll(html)
            val candidates = unpackedBlocks + html
            val streams = LinkedHashMap<String, VideoStream>()
            var vttUrl: String? = null

            for (text in candidates) {
                if (vttUrl == null) {
                    vttUrl = vttUrlRegex.find(text)?.groupValues?.get(1)
                        ?.let { VideoSiteSupport.resolveAbsolute(assetOrigin, it) }
                        ?.ifBlank { null }
                }
                findPlaylistUrl(text)?.let { playlistUrl ->
                    streams.putIfAbsent(
                        "auto",
                        VideoStream(
                            quality = "auto",
                            label = "自动",
                            url = playlistUrl,
                            isHls = true,
                            mimeTypeHint = "application/vnd.apple.mpegurl",
                        ),
                    )
                }
                for (match in namedSourceRegex.findAll(text)) {
                    val rawTier = match.groupValues[1].toIntOrNull() ?: continue
                    val streamUrl = match.groupValues[2].trim()
                    val height = when {
                        rawTier >= 1200 -> 720
                        rawTier >= 800 -> 480
                        rawTier in 144..2160 -> rawTier
                        else -> 0
                    }
                    val label = if (height > 0) "${height}p" else "${rawTier}p"
                    if (streams.values.none { it.url == streamUrl }) {
                        streams.putIfAbsent(
                            label,
                            VideoStream(
                                quality = label,
                                label = label,
                                url = streamUrl,
                                isHls = true,
                                mimeTypeHint = "application/vnd.apple.mpegurl",
                            ),
                        )
                    }
                }
                if (streams.isNotEmpty() && text !== html) break
            }

            val ordered = streams.values.sortedWith(
                compareByDescending<VideoStream> { it.quality == "auto" }
                    .thenByDescending { VideoSiteSupport.parseStreamHeight(it.label) },
            )
            return ordered to vttUrl
        }

        private fun findPlaylistUrl(text: String): String? =
            playlistRegex.find(text)?.groupValues?.get(1)

        fun parseDetail(
            doc: Document,
            canonicalUrl: String,
            assetOrigin: String,
            streams: List<VideoStream>,
            seekPreviewVttUrl: String? = null,
        ): VideoDetail {
            val id = canonicalUrl.trimEnd('/').substringAfterLast('/')
            val jsonLd = VideoJsonLdSupport.extractJsonLdVideoMetadata(doc)
            val heading = HtmlUrlCleaner.cleanText(doc.selectFirst("h1")?.text().orEmpty())
                .ifBlank { jsonLd?.title.orEmpty() }
            val posterRaw = doc.selectFirst("video.player")?.attr("data-poster").orEmpty()
                .ifBlank { doc.selectFirst("meta[property=og:image]")?.attr("content").orEmpty() }
                .ifBlank { jsonLd?.thumbnailUrl.orEmpty() }
            val durationRaw = doc.selectFirst("meta[property=og:video:duration]")?.attr("content").orEmpty()
            val durationSeconds = VideoSiteSupport.parseDurationSeconds(durationRaw) ?: jsonLd?.durationSeconds
            val description = HtmlUrlCleaner.cleanText(
                doc.selectFirst("meta[property=og:description]")?.attr("content").orEmpty(),
            ).ifBlank { jsonLd?.description.orEmpty() }
            val dateLabel = VideoSiteSupport.extractDateLabel(
                doc.selectFirst("time[datetime]")?.attr("datetime")?.takeIf { it.isNotBlank() }
                    ?: doc.selectFirst("time")?.text()?.takeIf { it.isNotBlank() }
                    ?: doc.select("div.text-secondary, span.font-medium").map { it.text() }
                        .firstOrNull { VideoSiteSupport.extractDateLabel(it) != null },
            ) ?: jsonLd?.uploadDate

            val authors = doc.select("a[href*=/actresses/]").mapNotNull { a ->
                val rawSlug = a.attr("href").substringAfter("/actresses/").substringBefore('?').substringBefore('#').trimEnd('/')
                if (rawSlug.isBlank() || rawSlug == "ranking" || rawSlug.contains('/')) return@mapNotNull null
                val slug = HtmlUrlCleaner.decodeUrlComponent(rawSlug)
                val name = HtmlUrlCleaner.cleanText(a.text()).ifBlank { slug }
                AuthorRef(id = slug, name = name, role = "actress", url = "$BASE_URL/actresses/$rawSlug")
            }.distinctBy { it.id }

            val genreTags = doc.select("a[href*=/genres/]").mapNotNull { a ->
                val rawSlug = a.attr("href").substringAfter("/genres/").substringBefore('?').substringBefore('#').trimEnd('/')
                if (rawSlug.isBlank() || rawSlug.contains('/')) return@mapNotNull null
                val slug = HtmlUrlCleaner.decodeUrlComponent(rawSlug)
                val label = HtmlUrlCleaner.cleanText(a.text()).ifBlank { slug }
                TagRef(slug = slug, label = label, url = "$BASE_URL/genres/$rawSlug")
            }
            val extraTags = doc.select("a[href*=/tags/]").mapNotNull { a ->
                val rawSlug = a.attr("href").substringAfter("/tags/").substringBefore('?').substringBefore('#').trimEnd('/')
                if (rawSlug.isBlank() || rawSlug.contains('/')) return@mapNotNull null
                val slug = HtmlUrlCleaner.decodeUrlComponent(rawSlug)
                val label = HtmlUrlCleaner.cleanText(a.text()).ifBlank { slug }
                TagRef(slug = slug, label = label, url = "$BASE_URL/tags/$rawSlug")
            }
            val tags = (genreTags + extraTags).distinctBy { it.slug }

            val categories = buildList {
                listOf(
                    "/makers/" to "maker",
                    "/series/" to "series",
                    "/labels/" to "label",
                ).forEach { (segment, ns) ->
                    doc.select("a[href*=$segment]").forEach { a ->
                        val rawSlug = a.attr("href").substringAfter(segment).substringBefore('?').substringBefore('#').trimEnd('/')
                        if (rawSlug.isBlank() || rawSlug.contains('/')) return@forEach
                        val slug = HtmlUrlCleaner.decodeUrlComponent(rawSlug)
                        val label = HtmlUrlCleaner.cleanText(a.text()).ifBlank { slug }
                        add(TagRef(slug = slug, label = label, namespace = ns, url = "$BASE_URL$segment$rawSlug"))
                    }
                }
            }.distinctBy { "${it.namespace}:${it.slug}" }

            val related = parseCards(doc, assetOrigin).filter { it.id != id }

            val item = MediaItem(
                siteId = SiteId.MISSAV,
                id = id,
                url = canonicalUrl,
                kind = MediaKind.VIDEO,
                title = heading.ifBlank { "作品 $id" },
                coverUrl = VideoSiteSupport.resolveAbsolute(assetOrigin, posterRaw),
                durationSeconds = durationSeconds,
                views = jsonLd?.views,
                dateLabel = dateLabel,
                author = authors.firstOrNull(),
                tags = tags,
            )

            return VideoDetail(
                item = item,
                description = description,
                streams = streams,
                tags = tags,
                authors = authors,
                categories = categories,
                related = related,
                seekPreviewVttUrl = seekPreviewVttUrl,
            )
        }
    }
}
