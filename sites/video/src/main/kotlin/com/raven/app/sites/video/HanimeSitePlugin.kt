package com.raven.app.sites.video

import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.model.AdvancedFilterField
import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.ComicLanguage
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
import com.raven.app.core.sitespi.AuthProvider
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteSessionStore
import com.raven.app.core.sitespi.VideoSource
import com.raven.app.core.sitespi.numberedFeedPage
import com.raven.app.core.sitespi.suspendRunCatching
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import org.jsoup.Jsoup
import org.jsoup.nodes.Document

/**
 * Hanime1 (`hanime1.me`) — Laravel SSR anime/hentai video site.
 * All browse, genre, tag, brand, year/month, and search routes funnel through `/search?...`.
 */
class HanimeSitePlugin(
    private val http: HttpClientAdapter,
    private val sessionStore: SiteSessionStore,
    private val rateLimitBackoffMs: Long = 1_000L,
) : SitePlugin {

    override val descriptor: SiteDescriptor = DESCRIPTOR

    override val feedSource: FeedSource = object : FeedSource {
        override suspend fun loadHome(language: ComicLanguage): HomeFeed = coroutineScope {
            val recentRequest = FeedRequest(
                siteId = SiteId.HANIME1,
                section = "recent",
                sort = FeedSort.DEFAULT,
            )
            val todayRequest = FeedRequest(
                siteId = SiteId.HANIME1,
                section = "today",
                sort = FeedSort.POPULAR,
            )
            val recentDeferred = async { loadFeed(recentRequest) }
            val todayDeferred = async { suspendRunCatching { loadFeed(todayRequest) }.getOrNull() }
            val recentPage = recentDeferred.await()
            val todayPage = todayDeferred.await()
            VideoSiteSupport.buildHomeFeed(
                siteId = SiteId.HANIME1,
                primaryTitle = "最新上市",
                primaryPage = recentPage,
                primarySeeAll = recentRequest,
                rankedTitle = "本日排行",
                rankedPage = todayPage,
                rankedSeeAll = todayRequest,
            )
        }

        override suspend fun loadFeed(request: FeedRequest): FeedPage {
            VideoSiteSupport.validateFilters(request.advancedFilters, SiteId.HANIME1)
            // Account sections address /user/<uid>/..., and the uid only exists after sign-in.
            val url = resolveFeedUrl(request, accountUserId = sessionStore.getSecret(SiteId.HANIME1, HANIME_USER_ID_KEY))
            val (response, html) = VideoSiteSupport.fetchHtml(
                http = http,
                siteId = SiteId.HANIME1,
                url = url,
                rateLimitBackoffMs = rateLimitBackoffMs,
            )
            val doc = Jsoup.parse(html, url)
            val rawCards = parseCards(doc, BASE_URL)
            val filtered = VideoSiteSupport.applyLocalFilters(
                items = rawCards,
                filters = request.advancedFilters,
                filterDuration = true,
                filterRating = true,
            )
            val current = request.page.coerceAtLeast(1)
            val lastPage = doc.select("ul.pagination a[href*=page]").mapNotNull { anchor ->
                pageParamRegex.find(anchor.attr("href"))?.groupValues?.get(1)?.toIntOrNull()
            }.maxOrNull()
            val heading = HtmlUrlCleaner.cleanText(
                doc.selectFirst("h1, .horizontal-row-title h3")?.text().orEmpty(),
            ).ifBlank { null }
            return numberedFeedPage(
                items = filtered,
                page = current,
                lastPage = lastPage,
                title = heading,
                fromCache = response.fromCache,
            )
        }

        override fun supportedSorts(request: FeedRequest): List<FeedSort> = when {
            !request.query.isNullOrBlank() -> SEARCH_SORTS
            request.section in setOf("my_likes", "my_saves", "my_subscriptions") -> listOf(FeedSort.NEWEST)
            request.section in setOf("today", "week", "month", "watching") -> listOf(FeedSort.POPULAR)
            request.section == "liked" -> listOf(FeedSort.LIKES)
            request.section.isNullOrBlank() || request.section == "recent" -> descriptor.feedSorts
            else -> listOf(FeedSort.NEWEST, FeedSort.VIEWS, FeedSort.LIKES, FeedSort.POPULAR, FeedSort.DURATION)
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
        override val supportsExcludeTags: Boolean = false
        override fun supportedSearchSorts(scope: SearchScope): List<FeedSort> = SEARCH_SORTS
    }

    override val videoSource: VideoSource = object : VideoSource {
        override suspend fun loadVideoDetail(url: String): VideoDetail {
            val target = VideoSiteSupport.resolveAbsolute(BASE_URL, url)
                .takeIf { resolved ->
                    val parsed = UrlSanitizer.parseUriOrNull(resolved)
                    parsed != null && UrlSanitizer.isHttpsUrl(resolved) && descriptor.matchesHost(parsed.host.orEmpty())
                }
                ?: throw SiteException.ParseError("无法识别 Hanime1 视频地址", siteId = SiteId.HANIME1)
            val (_, html) = VideoSiteSupport.fetchHtml(
                http = http,
                siteId = SiteId.HANIME1,
                url = target,
                rateLimitBackoffMs = rateLimitBackoffMs,
            )
            return parseDetail(Jsoup.parse(html, target), target, BASE_URL)
        }
    }

    override val authProvider: AuthProvider = HanimeAuthProvider(http, sessionStore)

    override val linkResolver: LinkResolver = object : LinkResolver {
        override fun canHandle(url: String): Boolean {
            val host = UrlSanitizer.extractHost(url) ?: return false
            return descriptor.matchesHost(host)
        }

        override fun canonicalize(url: String): String? {
            if (!canHandle(url)) return null
            videoId(url)?.let { id -> return "$BASE_URL/watch?v=$id" }
            return UrlSanitizer.normalizeHttpsUrl(url)
        }

        override fun resolve(url: String): ResolvedLink? {
            if (!canHandle(url)) return null
            val uri = UrlSanitizer.parseUriOrNull(url) ?: return null
            videoId(url)?.let { id ->
                return ResolvedLink.Video(
                    siteId = SiteId.HANIME1,
                    id = id,
                    canonicalUrl = "$BASE_URL/watch?v=$id",
                )
            }
            val params = VideoSiteSupport.parseQueryParams(uri)
            val tags = params["tags[]"].orEmpty().filter { it.isNotBlank() }
            val genre = params["genre"]?.firstOrNull()?.takeIf { it.isNotBlank() }
            val query = params["query"]?.firstOrNull()?.takeIf { it.isNotBlank() }
            val brand = params["brands[]"]?.firstOrNull()?.takeIf { it.isNotBlank() }
            val year = params["year"]?.firstOrNull()?.let { yearExtractRegex.find(it)?.groupValues?.get(1)?.toIntOrNull() }
            val month = params["month"]?.firstOrNull()?.let { monthExtractRegex.find(it)?.groupValues?.get(1)?.toIntOrNull() }
            val page = params["page"]?.firstOrNull()?.toIntOrNull()?.coerceAtLeast(1) ?: 1
            val sortParam = params["sort"]?.firstOrNull()
            val mappedSection = sortKeyMap.entries.firstOrNull { it.value == sortParam }?.key

            val filters = AdvancedSearchFilters(
                includeTags = if (query != null) tags else tags.drop(1),
                category = if (query != null || tags.isNotEmpty()) genre else null,
                brand = brand,
                year = year,
                month = month,
            )

            val resolvedSort = parseHanimeSort(sortParam)
            return when {
                query != null -> ResolvedLink.Feed(
                    FeedRequest(
                        siteId = SiteId.HANIME1,
                        query = query,
                        scope = SearchScope.ALL,
                        sort = resolvedSort ?: FeedSort.RELEVANCE,
                        page = page,
                        advancedFilters = filters,
                    ),
                )
                tags.isNotEmpty() -> ResolvedLink.Feed(
                    FeedRequest(
                        siteId = SiteId.HANIME1,
                        query = tags.first(),
                        scope = SearchScope.TAG,
                        sort = resolvedSort ?: FeedSort.DEFAULT,
                        page = page,
                        advancedFilters = filters,
                    ),
                )
                genre != null -> ResolvedLink.Feed(
                    FeedRequest(
                        siteId = SiteId.HANIME1,
                        category = genre,
                        sort = resolvedSort ?: FeedSort.DEFAULT,
                        page = page,
                        advancedFilters = filters,
                    ),
                )
                mappedSection != null -> ResolvedLink.Feed(
                    FeedRequest(
                        siteId = SiteId.HANIME1,
                        section = mappedSection,
                        page = page,
                        advancedFilters = filters,
                    ),
                )
                brand != null || year != null || month != null -> ResolvedLink.Feed(
                    FeedRequest(
                        siteId = SiteId.HANIME1,
                        page = page,
                        advancedFilters = filters,
                    ),
                )
                else -> null
            }
        }
    }

    companion object {
        const val BASE_URL: String = "https://hanime1.me"
        private const val HANIME_USER_ID_KEY = HanimeAuthProvider.HANIME_USER_ID_KEY

        private val USER_ID_REGEX = Regex("/user/(\\d+)")

        private val videoHrefRegex = Regex("[?&]v=(\\d+)")
        private val pageParamRegex = Regex("[?&]page=(\\d+)")
        private val yearExtractRegex = Regex("(\\d{4})")
        private val monthExtractRegex = Regex("(\\d{1,2})")

        val sortKeyMap: Map<String, String> = mapOf(
            "recent" to "最新上市",
            "upload" to "最新上傳",
            "today" to "本日排行",
            "week" to "本週排行",
            "month" to "本月排行",
            "popular" to "觀看次數",
            "liked" to "讚好比例",
            "longest" to "時長最長",
            "watching" to "他們在看",
        )

        val genreKeys: Set<String> = setOf(
            "裏番",
            "泡麵番",
            "Motion Anime",
            "3DCG",
            "2.5D",
            "2D動畫",
            "AI生成",
            "MMD",
            "Cosplay",
            "新番預告",
        )

        val SEARCH_SORTS: List<FeedSort> = listOf(
            FeedSort.RELEVANCE, FeedSort.NEWEST, FeedSort.VIEWS, FeedSort.VIEWS_TODAY,
            FeedSort.VIEWS_WEEK, FeedSort.VIEWS_MONTH, FeedSort.LIKES, FeedSort.POPULAR, FeedSort.DURATION,
        )

        val DESCRIPTOR: SiteDescriptor = SiteDescriptor(
            id = SiteId.HANIME1,
            displayName = "Hanime1",
            shortName = "Hanime1",
            primaryKind = MediaKind.VIDEO,
            defaultHost = "hanime1.me",
            capabilities = setOf(
                SiteCapability.FEED,
                SiteCapability.EXPLORE,
                SiteCapability.SEARCH,
                SiteCapability.ADVANCED_SEARCH,
                SiteCapability.TAGS,
                SiteCapability.AUTHORS,
                SiteCapability.COMMENTS,
                SiteCapability.RELATED,
                SiteCapability.AUTH,
                SiteCapability.STREAM_QUALITIES,
                SiteCapability.CHALLENGE_VERIFICATION,
            ),
            accessNote = "部分页面受 Cloudflare 安全验证保护，遇到验证提示时点击「打开安全验证」手动完成即可。",
            feedSorts = listOf(
                FeedSort.NEWEST, FeedSort.VIEWS, FeedSort.VIEWS_TODAY, FeedSort.VIEWS_WEEK,
                FeedSort.VIEWS_MONTH, FeedSort.LIKES, FeedSort.POPULAR, FeedSort.DURATION,
            ),
            sections = listOf(
                SiteSectionSpec("recent", "最新上市", "刚上架的作品", defaultSort = FeedSort.DEFAULT),
                SiteSectionSpec("upload", "最新上傳", defaultSort = FeedSort.NEWEST),
                SiteSectionSpec("today", "本日排行", defaultSort = FeedSort.POPULAR),
                SiteSectionSpec("week", "本週排行", defaultSort = FeedSort.POPULAR),
                SiteSectionSpec("month", "本月排行", defaultSort = FeedSort.POPULAR),
                SiteSectionSpec("popular", "觀看次數", defaultSort = FeedSort.VIEWS),
                SiteSectionSpec("liked", "讚好比例", defaultSort = FeedSort.LIKES),
                SiteSectionSpec("watching", "他們在看", defaultSort = FeedSort.POPULAR),
                // Native account surfaces (require sign-in), mirroring Han1meViewer's MyList types.
                SiteSectionSpec("my_likes", "我喜欢的影片", subtitle = "需登录 Hanime1 账号", requiresAuth = true),
                SiteSectionSpec("my_saves", "稍后再看", subtitle = "需登录 Hanime1 账号", requiresAuth = true),
                SiteSectionSpec("my_subscriptions", "我的订阅", subtitle = "需登录 Hanime1 账号", requiresAuth = true),
                SiteSectionSpec("裏番", "裏番", category = "裏番"),
                SiteSectionSpec("泡麵番", "泡麵番", category = "泡麵番"),
                SiteSectionSpec("Motion Anime", "Motion Anime", category = "Motion Anime"),
                SiteSectionSpec("3DCG", "3DCG", category = "3DCG"),
                SiteSectionSpec("2.5D", "2.5D", category = "2.5D"),
                SiteSectionSpec("2D動畫", "2D動畫", category = "2D動畫"),
                SiteSectionSpec("AI生成", "AI生成", category = "AI生成"),
                SiteSectionSpec("MMD", "MMD", category = "MMD"),
                SiteSectionSpec("Cosplay", "Cosplay", category = "Cosplay"),
                SiteSectionSpec("新番預告", "新番預告", category = "新番預告"),
            ),
            featuredSectionIds = listOf("recent", "today", "my_likes", "my_saves", "my_subscriptions"),
            searchScopes = listOf(
                SearchScope.ALL,
                SearchScope.TAG,
                SearchScope.AUTHOR,
            ),
            supportedFilters = setOf(
                AdvancedFilterField.INCLUDE_TAGS,
                AdvancedFilterField.CATEGORY,
                AdvancedFilterField.BRAND,
                AdvancedFilterField.YEAR,
                AdvancedFilterField.MONTH,
                AdvancedFilterField.DURATION,
                AdvancedFilterField.RATING,
            ),
            networkProfile = SiteNetworkProfile(
                userAgent = SiteNetworkProfile.DEFAULT_MOBILE_UA,
                referer = "$BASE_URL/",
                mediaReferer = "$BASE_URL/",
                useBrowserChallengeHtml = true,
            ),
        )

        fun videoId(url: String): String? = videoHrefRegex.find(url)?.groupValues?.get(1)

        fun resolveFeedUrl(
            request: FeedRequest,
            baseUrl: String = BASE_URL,
            accountUserId: String? = null,
        ): String {
            VideoSiteSupport.validateFilters(request.advancedFilters, SiteId.HANIME1)
            val params = LinkedHashMap<String, String>()
            val query = request.query?.trim().orEmpty()
            val category = request.category?.trim().orEmpty()
            val section = request.section?.trim().orEmpty()
            val tagValues = LinkedHashSet<String>()

            if (query.isNotEmpty()) {
                when (request.scope) {
                    SearchScope.TAG -> tagValues.add(query)
                    SearchScope.AUTHOR -> params["brands[]"] = query
                    SearchScope.ALL, SearchScope.CHARACTER -> params["query"] = query
                }
            }
            if (category.isNotEmpty()) {
                params["genre"] = category
            } else if (section in genreKeys) {
                params["genre"] = section
            } else if (section.isNotEmpty()) {
                sortKeyMap[section]?.let { params["sort"] = it }
            }

            val f = request.advancedFilters
            val filterCategory = f.category?.trim().orEmpty()
            if (filterCategory.isNotEmpty() && params["genre"] == null) {
                params["genre"] = filterCategory
            }
            val filterBrand = f.brand?.trim().orEmpty()
            if (filterBrand.isNotEmpty()) {
                params["brands[]"] = filterBrand
            }
            val filterYear = f.year
            if (filterYear != null && filterYear > 0) {
                params["year"] = "$filterYear 年"
            }
            val filterMonth = f.month
            if (filterMonth != null && filterMonth > 0) {
                params["month"] = "$filterMonth 月"
            }
            val minMinutes = f.minDurationMinutes ?: 0
            val maxMinutes = f.maxDurationMinutes ?: 0
            if (minMinutes > 0) {
                params["duration"] = "$minMinutes 分鐘 +"
            } else if (maxMinutes > 0) {
                params["duration"] = "0 - $maxMinutes 分鐘"
            }

            f.includeTags.map { it.trim() }.filter { it.isNotEmpty() }.forEach { tagValues.add(it) }

            val mappedSort = sortToHanime(request.sort)
            if (mappedSort.isNotEmpty() && (params["sort"] == null || section.isEmpty() || section == "recent")) {
                params["sort"] = mappedSort
            }
            if (params["genre"] == null && params["query"] == null && tagValues.isEmpty() && params["sort"] == null) {
                params["sort"] = "最新上市"
            }

            val page = request.page.coerceAtLeast(1)

            // Native account surfaces: /user/<uid>/likes | saves | SL (see Han1meViewer MyListType).
            val nativeAccountPath = when (section) {
                "my_likes" -> "likes"
                "my_saves" -> "saves"
                "my_subscriptions" -> "SL"
                else -> null
            }
            if (nativeAccountPath != null) {
                // Account pages live outside /search, so the caller supplies the resolved user id.
                val uid = accountUserId?.trim().orEmpty().ifBlank {
                    throw SiteException.AuthRequired(
                        "请先登录 Hanime1 账号以查看该分区", siteId = SiteId.HANIME1,
                    )
                }
                return buildString {
                    append(baseUrl.trimEnd('/'))
                    append("/user/").append(uid).append('/').append(nativeAccountPath)
                    if (page > 1) append("?page=").append(page)
                }
            }

            if (page > 1) {
                params["page"] = page.toString()
            }

            val pairs = buildList {
                params.forEach { (k, v) -> add(k to v) }
                tagValues.forEach { tag -> add("tags[]" to tag) }
            }
            val encodedQuery = pairs.joinToString("&") { (k, v) ->
                "${HtmlUrlCleaner.encodeQueryParam(k)}=${HtmlUrlCleaner.encodeQueryParam(v)}"
            }
            return "${baseUrl.trimEnd('/')}/search?$encodedQuery"
        }

        private fun sortToHanime(sort: FeedSort): String = when (sort) {
            FeedSort.NEWEST -> "最新上傳"
            FeedSort.VIEWS -> "觀看次數"
            FeedSort.VIEWS_TODAY -> "本日排行"
            FeedSort.VIEWS_WEEK -> "本週排行"
            FeedSort.VIEWS_MONTH -> "本月排行"
            FeedSort.LIKES, FeedSort.RATING -> "讚好比例"
            FeedSort.DURATION -> "時長最長"
            FeedSort.POPULAR, FeedSort.RANDOM, FeedSort.TRENDING -> "本日排行"
            FeedSort.RELEVANCE, FeedSort.DEFAULT, FeedSort.OLDEST -> ""
        }

        private fun parseHanimeSort(raw: String?): FeedSort? = when (raw) {
            "最新上市", "最新上傳" -> FeedSort.NEWEST
            "觀看次數" -> FeedSort.VIEWS
            "讚好比例" -> FeedSort.LIKES
            "時長最長" -> FeedSort.DURATION
            "本日排行" -> FeedSort.VIEWS_TODAY
            "本週排行" -> FeedSort.VIEWS_WEEK
            "本月排行" -> FeedSort.VIEWS_MONTH
            else -> null
        }

        /**
         * Hanime1 renders its signed-in header with an `/user/<uid>` link; that numeric id is what
         * the native `/user/<uid>/likes|saves|SL` sections need. Returns null on anonymous pages.
         */
        fun extractUserId(html: String): String? =
            USER_ID_REGEX.find(html)?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }

        fun persistAccountUserId(store: com.raven.app.core.sitespi.SiteSessionStore, userId: String?) {
            if (userId.isNullOrBlank()) return
            store.saveSecret(SiteId.HANIME1, HANIME_USER_ID_KEY, userId)
        }

        fun parseCards(doc: Document, baseUrl: String = BASE_URL): List<MediaItem> =
            HanimeParser.parseCards(doc, baseUrl)

        fun parseDetail(doc: Document, fallbackUrl: String, baseUrl: String = BASE_URL): VideoDetail =
            HanimeParser.parseDetail(doc, fallbackUrl, baseUrl)
    }
}
