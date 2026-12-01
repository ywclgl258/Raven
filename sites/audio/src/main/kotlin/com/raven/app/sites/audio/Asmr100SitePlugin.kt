package com.raven.app.sites.audio

import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.AdvancedFilterField
import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.DirectoryEntry
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSection
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.HomeFeed
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.model.VideoStream
import com.raven.app.core.sitespi.AuthProvider
import com.raven.app.core.sitespi.DirectorySource
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.LruCache
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.SiteHttpMethod
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRequestKind
import com.raven.app.core.sitespi.SiteSessionStore
import com.raven.app.core.sitespi.VideoSource
import com.raven.app.core.sitespi.suspendRunCatching
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import java.io.IOException
import java.util.Locale
import java.util.UUID
import kotlin.random.Random

/**
 * ASMR Online（`www.asmr-100.com` / `asmr.one`）— 同人音声聚合站。
 *
 * 全部数据来自 Kikoeru 公开 REST API（`api.asmr-200.com`，故障自动切 `api.asmr-300.com` / `api.asmr.one`）：
 * - 目录列表：`GET /api/works?order=...&sort=...&page=N&pageSize=24[&subtitle=1][&seed=...]`
 * - 热门作品：`POST /api/recommender/popular`（免登录，支持 `keyword` DSL 与 `subtitle=1`）
 * - 推荐作品：`POST /api/recommender/recommend-for-user`（免登录匿名 `recommenderUuid` 可用，登录 `/api/auth/me` 后同步账号偏好）
 * - 检索与高级筛选：`POST /api/search/`（支持 `$tag:`、`$-tag:`、`$va:`、`$circle:`、`$lang:`、`$age:`、`$rate:`、`$duration:`、`$-duration:` 与 `subtitle=1`）
 * - 索引目录：`GET /api/tags/`、`GET /api/vas/`、`GET /api/circles/`
 * - 作品详情与音轨树：`GET /api/work/{numericId}`、`GET /api/tracks/{numericId}?v=2`
 *
 * 音声作品复用 [VideoSource] 承载：流 URL 为直连音频，播放层按 `MediaKind.AUDIO` 自动路由至音声播放页。
 */
class Asmr100SitePlugin(
    private val http: HttpClientAdapter,
    private val sessionStore: SiteSessionStore = InMemorySiteSessionStore(),
    private val rateLimitBackoffMs: Long = 1_000L,
    private val randomSeedProvider: () -> Int = { Random.nextInt(1, 999_999) },
    private val recommenderUuidProvider: () -> String = { UUID.randomUUID().toString() },
) : SitePlugin {

    override val descriptor: SiteDescriptor = DESCRIPTOR

    private val asmrAuthProvider = Asmr100AuthProvider(
        http = http,
        sessionStore = sessionStore,
        rateLimitBackoffMs = rateLimitBackoffMs,
        recommenderUuidProvider = recommenderUuidProvider,
    )

    override val authProvider: AuthProvider = asmrAuthProvider

    /** `workId (RJ/BJ/VJ...) -> numeric API id` cache populated from feeds/search to avoid extra round-trips. */
    private val workNumericIdCache = LruCache<String, Int>(
        maxEntries = 512,
        ttlMs = WORK_ID_CACHE_TTL_MS,
    )

    /** Caches full `/api/tags/`, `/api/vas/`, `/api/circles/` directory lists for responsive local paging & search. */
    private val directoryCache = LruCache<String, List<DirectoryEntry>>(
        maxEntries = 8,
        ttlMs = DIRECTORY_CACHE_TTL_MS,
    )

    /** Remembers untyped `SearchScope.AUTHOR` queries that resolved via `$circle:` fallback for page 2+. */
    private val authorCircleFallbackCache = LruCache<String, Boolean>(
        maxEntries = 128,
        ttlMs = DIRECTORY_CACHE_TTL_MS,
    )

    @Volatile
    private var lastRandomSeed: Int = 42

    override val feedSource: FeedSource = object : FeedSource {
        override suspend fun loadHome(language: ComicLanguage): HomeFeed = loadHome(language, emptyList())

        override suspend fun loadHome(
            language: ComicLanguage,
            excludeTags: List<String>,
        ): HomeFeed = coroutineScope {
            val filters = if (excludeTags.isEmpty()) {
                AdvancedSearchFilters()
            } else {
                AdvancedSearchFilters(excludeTags = excludeTags)
            }
            val latestRequest = FeedRequest(
                siteId = SITE_ID,
                section = Asmr100QueryBuilder.SECTION_LATEST,
                sort = FeedSort.NEWEST,
                language = language,
                advancedFilters = filters,
            )
            val popularRequest = FeedRequest(
                siteId = SITE_ID,
                section = Asmr100QueryBuilder.SECTION_POPULAR,
                sort = FeedSort.POPULAR,
                language = language,
                advancedFilters = filters,
            )
            val recommenderRequest = FeedRequest(
                siteId = SITE_ID,
                section = Asmr100QueryBuilder.SECTION_RECOMMENDER,
                sort = FeedSort.TRENDING,
                language = language,
                advancedFilters = filters,
            )
            val recommendRequest = FeedRequest(
                siteId = SITE_ID,
                section = Asmr100QueryBuilder.SECTION_RECOMMEND,
                sort = FeedSort.TRENDING,
                language = language,
                advancedFilters = filters,
            )
            val subtitledRequest = FeedRequest(
                siteId = SITE_ID,
                section = Asmr100QueryBuilder.SECTION_SUBTITLED,
                category = Asmr100QueryBuilder.SECTION_SUBTITLED,
                sort = FeedSort.POPULAR,
                language = language,
                advancedFilters = filters,
            )
            val topRatedRequest = FeedRequest(
                siteId = SITE_ID,
                section = Asmr100QueryBuilder.SECTION_TOP_RATED,
                sort = FeedSort.RATING,
                language = language,
                advancedFilters = filters,
            )

            val latestDeferred = async { loadFeed(latestRequest) }
            val popularDeferred = async {
                suspendRunCatching { loadFeed(recommenderRequest) }
                    .getOrNull()
                    ?.takeIf { it.items.isNotEmpty() }
                    ?.let { it to recommenderRequest }
                    ?: suspendRunCatching { loadFeed(popularRequest) }
                        .getOrNull()
                        ?.let { it to popularRequest }
            }
            val recommendDeferred = async {
                suspendRunCatching { loadFeed(recommendRequest) }.getOrNull()
            }
            val subtitledDeferred = async { suspendRunCatching { loadFeed(subtitledRequest) }.getOrNull() }
            val topRatedDeferred = async { suspendRunCatching { loadFeed(topRatedRequest) }.getOrNull() }

            val latestPage = latestDeferred.await()
            val popularPair = popularDeferred.await()
            val popularPage = popularPair?.first
            val popularSeeAll = popularPair?.second ?: popularRequest
            val recommendPage = recommendDeferred.await()
            val subtitledPage = subtitledDeferred.await()
            val topRatedPage = topRatedDeferred.await()

            val distinctRecommendPage = recommendPage?.takeIf { rec ->
                rec.items.isNotEmpty() &&
                    (
                        popularPage == null ||
                            popularPage.items.isEmpty() ||
                            rec.items.take(3).map { it.id } != popularPage.items.take(3).map { it.id }
                        )
            }

            val sections = buildList {
                if (popularPage != null && popularPage.items.isNotEmpty()) {
                    add(
                        FeedSection(
                            id = "top-popular",
                            title = if (popularSeeAll.section == Asmr100QueryBuilder.SECTION_RECOMMENDER) {
                                "热门作品"
                            } else {
                                "人气音声"
                            },
                            items = popularPage.items.take(10),
                            seeAllRequest = popularSeeAll,
                            isRanked = true,
                        ),
                    )
                }
                if (distinctRecommendPage != null) {
                    add(
                        FeedSection(
                            id = "recommended",
                            title = "推荐作品",
                            subtitle = "个性化推荐音声",
                            items = distinctRecommendPage.items.take(10),
                            seeAllRequest = recommendRequest,
                        ),
                    )
                }
                if (subtitledPage != null && subtitledPage.items.isNotEmpty()) {
                    add(
                        FeedSection(
                            id = "subtitled",
                            title = "带字幕精选",
                            subtitle = "含 LRC / VTT 字幕",
                            items = subtitledPage.items.take(10),
                            seeAllRequest = subtitledRequest,
                        ),
                    )
                }
                if (topRatedPage != null && topRatedPage.items.isNotEmpty()) {
                    add(
                        FeedSection(
                            id = "top-rated",
                            title = "高分精选",
                            items = topRatedPage.items.take(10),
                            seeAllRequest = topRatedRequest,
                            isRanked = true,
                        ),
                    )
                }
                if (latestPage.items.isNotEmpty()) {
                    add(
                        FeedSection(
                            id = "latest",
                            title = "最新音声",
                            items = latestPage.items,
                            seeAllRequest = latestRequest,
                        ),
                    )
                }
            }

            val heroCandidates = buildList {
                popularPage?.items?.let(::addAll)
                recommendPage?.items?.let(::addAll)
                subtitledPage?.items?.let(::addAll)
                addAll(latestPage.items)
            }.distinctBy { it.id }.take(6)

            HomeFeed(
                siteId = SITE_ID,
                heroItems = heroCandidates,
                sections = sections,
                primaryFeedPage = latestPage,
                fromCache = latestPage.fromCache,
            )
        }

        override suspend fun loadFeed(request: FeedRequest): FeedPage {
            val page = request.page.coerceAtLeast(1)
            val seed = resolveRandomSeed(request, page)
            val plan = Asmr100QueryBuilder.buildFeedPlan(
                request = request,
                apiBase = API_BASE,
                randomSeed = seed,
                recommenderUuidProvider = asmrAuthProvider::resolveRecommenderUuid,
            )
            val rawQuery = request.query?.trim().orEmpty()
            val responseText = when (plan) {
                is Asmr100FeedPlan.WorksGet -> getApiJson(plan.url)
                is Asmr100FeedPlan.PopularPost -> postApiJson(
                    path = "/api/recommender/popular",
                    body = plan.body.toString(),
                    allowCache = true,
                )
                is Asmr100FeedPlan.RecommendForUserPost -> postApiJson(
                    path = "/api/recommender/recommend-for-user",
                    body = plan.body.toString(),
                    allowCache = false,
                )
                is Asmr100FeedPlan.SearchPost -> executeSearchPlan(request, rawQuery, page, plan)
            }
            return parseFeedResponse(
                responseText = responseText,
                request = request,
                page = page,
                isUnfilteredCatalog = plan is Asmr100FeedPlan.WorksGet && rawQuery.isEmpty(),
            )
        }

        override fun supportedSorts(request: FeedRequest): List<FeedSort> = when {
            (
                request.section == Asmr100QueryBuilder.SECTION_RECOMMENDER ||
                    request.section == Asmr100QueryBuilder.SECTION_RECOMMEND
                ) && request.query.isNullOrBlank() ->
                listOf(FeedSort.TRENDING)
            !request.query.isNullOrBlank() -> Asmr100QueryBuilder.SUPPORTED_SEARCH_SORTS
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

        override val supportsExcludeTags: Boolean = true

        override fun supportedSearchSorts(scope: SearchScope): List<FeedSort> =
            Asmr100QueryBuilder.SUPPORTED_SEARCH_SORTS
    }

    override val directorySource: DirectorySource = object : DirectorySource {
        override suspend fun loadDirectory(
            section: String,
            page: Int,
            query: String?,
        ): List<DirectoryEntry> {
            val normalizedSection = section.trim().lowercase(Locale.ROOT)
                .ifBlank { Asmr100QueryBuilder.DIR_TAGS }
            val allEntries = loadAllDirectoryEntries(normalizedSection)
            val needle = query?.trim()?.lowercase(Locale.ROOT).orEmpty()
            val filtered = if (needle.isEmpty()) {
                allEntries
            } else {
                allEntries.filter { entry ->
                    entry.title.lowercase(Locale.ROOT).contains(needle) ||
                        entry.id.lowercase(Locale.ROOT).contains(needle) ||
                        entry.subtitle.lowercase(Locale.ROOT).contains(needle)
                }
            }
            val safePage = page.coerceAtLeast(1)
            val fromIndex = (safePage - 1) * Asmr100QueryBuilder.DIRECTORY_PAGE_SIZE
            if (fromIndex >= filtered.size) return emptyList()
            val toIndex = (fromIndex + Asmr100QueryBuilder.DIRECTORY_PAGE_SIZE).coerceAtMost(filtered.size)
            return filtered.subList(fromIndex, toIndex)
        }

        override fun directorySections(): List<SiteSectionSpec> =
            descriptor.sections.filter { it.isDirectory }
    }

    override val videoSource: VideoSource = object : VideoSource {
        override suspend fun loadVideoDetail(url: String): VideoDetail = coroutineScope {
            val workId = extractWorkId(url)
                ?: throw SiteException.ParseError("无法识别音声作品地址：$url", siteId = SITE_ID)
            val numericId = resolveNumericWorkId(workId)
                ?: throw SiteException.ParseError(
                    "未在 ASMR Online 索引中找到 $workId，可能已下架",
                    siteId = SITE_ID,
                )
            val workDeferred = async { parseJsonObject(getApiJson("$API_BASE/api/work/$numericId")) }
            val tracksDeferred = async { parseJsonNodes(getApiJson("$API_BASE/api/tracks/$numericId?v=2")) }
            val workJson = workDeferred.await()
            val tracksNodes = tracksDeferred.await()

            val trackSummary = Asmr100Parsers.parseTrackTree(tracksNodes)
            if (trackSummary.streams.isEmpty()) {
                throw SiteException.ParseError("作品没有可播放的音轨，可能已下架或为空", siteId = SITE_ID)
            }

            val parsedItem = Asmr100Parsers.workItemFromJson(workJson, preferMainCover = true)
            val baseExtra = buildMap<String, String> {
                parsedItem?.extra?.let(::putAll)
                put(EXTRA_API_ID, numericId.toString())
                if (trackSummary.subtitleCount > 0) {
                    put(Asmr100Parsers.EXTRA_SUBTITLE_COUNT, trackSummary.subtitleCount.toString())
                }
                if (trackSummary.scriptCount > 0) {
                    put(Asmr100Parsers.EXTRA_SCRIPT_COUNT, trackSummary.scriptCount.toString())
                }
                if (trackSummary.imageCount > 0) {
                    put(Asmr100Parsers.EXTRA_IMAGE_COUNT, trackSummary.imageCount.toString())
                }
            }
            val item = parsedItem
                ?.copy(
                    id = workId,
                    url = "$BASE_URL/work/$workId",
                    durationSeconds = parsedItem.durationSeconds
                        ?: trackSummary.totalDurationSeconds.takeIf { it > 0 },
                    extra = baseExtra,
                )
                ?: MediaItem(
                    siteId = SITE_ID,
                    id = workId,
                    url = "$BASE_URL/work/$workId",
                    kind = MediaKind.AUDIO,
                    title = "音声 $workId",
                    durationSeconds = trackSummary.totalDurationSeconds.takeIf { it > 0 },
                    extra = baseExtra,
                )

            val authors = Asmr100Parsers.voiceActorsFrom(workJson)
            val displayTags = Asmr100Parsers.parseWorkTags(workJson.arrayField("tags"), includeI18nAliases = false)
            val categories = Asmr100Parsers.buildWorkCategories(workJson)
            val description = Asmr100Parsers.buildWorkDescription(workJson, workId, trackSummary)
            val editionRelated = Asmr100Parsers.parseRelatedEditions(workJson, workId)
            val fetchedRelated = loadRelatedWorks(
                currentWorkId = workId,
                primaryVa = authors.firstOrNull()?.name,
                circleName = item.author?.name,
            )
            val related = (editionRelated + fetchedRelated)
                .filterNot { it.id.equals(workId, ignoreCase = true) }
                .distinctBy { it.id }
                .take(Asmr100QueryBuilder.RELATED_PAGE_SIZE)

            VideoDetail(
                item = item,
                description = description,
                streams = trackSummary.streams,
                downloadStreams = trackSummary.downloadStreams,
                tags = displayTags.ifEmpty { item.tags },
                authors = authors,
                categories = categories,
                related = related,
            )
        }

        override suspend fun refreshStreams(url: String): List<VideoStream> {
            val workId = extractWorkId(url)
                ?: throw SiteException.ParseError("无法识别音声作品地址：$url", siteId = SITE_ID)
            val numericId = resolveNumericWorkId(workId)
                ?: throw SiteException.ParseError("未找到音声作品 $workId", siteId = SITE_ID)
            val tracksNodes = parseJsonNodes(getApiJson("$API_BASE/api/tracks/$numericId?v=2"))
            val summary = Asmr100Parsers.parseTrackTree(tracksNodes)
            if (summary.streams.isEmpty()) {
                throw SiteException.ParseError("作品没有可播放的音轨", siteId = SITE_ID)
            }
            return summary.streams
        }

        override suspend fun refreshDownloadStreams(url: String): List<VideoStream> {
            val workId = extractWorkId(url)
                ?: throw SiteException.ParseError("无法识别音声作品地址：$url", siteId = SITE_ID)
            val numericId = resolveNumericWorkId(workId)
                ?: throw SiteException.ParseError("未找到音声作品 $workId", siteId = SITE_ID)
            val tracksNodes = parseJsonNodes(getApiJson("$API_BASE/api/tracks/$numericId?v=2"))
            val summary = Asmr100Parsers.parseTrackTree(tracksNodes)
            return (summary.downloadStreams + summary.streams).distinctBy { it.url }
        }
    }

    override val linkResolver: LinkResolver = object : LinkResolver {
        override fun canHandle(url: String): Boolean =
            UrlSanitizer.extractHost(url)?.let(descriptor::matchesHost) == true

        override fun canonicalize(url: String): String? {
            if (!canHandle(url)) return null
            extractWorkId(url)?.let { return "$BASE_URL/work/$it" }
            return UrlSanitizer.normalizeHttpsUrl(url)
        }

        override fun resolve(url: String): ResolvedLink? = Asmr100Parsers.resolveShareLink(url)
    }

    // ---- internal helpers ----

    private suspend fun executeSearchPlan(
        request: FeedRequest,
        rawQuery: String,
        page: Int,
        plan: Asmr100FeedPlan.SearchPost,
    ): String {
        val fallbackBody = plan.authorCircleFallbackBody
        val cacheKey = rawQuery.lowercase(Locale.ROOT)
        if (fallbackBody != null && page > 1 && authorCircleFallbackCache.get(cacheKey) == true) {
            return postApiJson("/api/search/", fallbackBody.toString(), allowCache = false)
        }
        val primaryText = postApiJson("/api/search/", plan.body.toString(), allowCache = false)
        if (fallbackBody == null || page != 1) return primaryText

        val primaryRoot = parseJsonObject(primaryText)
        val primaryWorks = primaryRoot.jsonArrayField("works")
        val primaryCount = primaryRoot.jsonObjectField("pagination")?.longField("totalCount") ?: 0L
        if (primaryWorks != null && primaryWorks.isEmpty() && primaryCount == 0L) {
            val fallbackText = suspendRunCatching {
                postApiJson("/api/search/", fallbackBody.toString(), allowCache = false)
            }.getOrNull()
            if (fallbackText != null) {
                val fallbackRoot = runCatching { parseJsonObject(fallbackText) }.getOrNull()
                val fallbackWorks = fallbackRoot?.jsonArrayField("works")
                if (fallbackWorks != null && fallbackWorks.isNotEmpty()) {
                    authorCircleFallbackCache.put(cacheKey, true)
                    return fallbackText
                }
            }
        } else {
            authorCircleFallbackCache.put(cacheKey, false)
        }
        return primaryText
    }

    private fun parseFeedResponse(
        responseText: String,
        request: FeedRequest,
        page: Int,
        isUnfilteredCatalog: Boolean,
    ): FeedPage {
        val root = parseJsonObject(responseText)
        val works = root.jsonArrayField("works")
            ?: throw SiteException.ParseError("音声列表缺少 works 数组，API 可能已改版", siteId = SITE_ID)
        val rawItems = works.mapNotNull { node -> node as? JsonObject }
            .mapNotNull { node ->
                val item = Asmr100Parsers.workItemFromJson(node)
                if (item != null) {
                    node.intField("id")?.let { numericId ->
                        workNumericIdCache.put(item.id.uppercase(Locale.ROOT), numericId)
                    }
                }
                item
            }
            .distinctBy { it.id }
        val items = Asmr100Parsers.applyLocalFilters(rawItems, request.advancedFilters)
        val pagination = root.jsonObjectField("pagination")
        val totalCount = pagination?.longField("totalCount") ?: 0L
        val pageSize = pagination?.intField("pageSize")?.takeIf { it > 0 } ?: PAGE_SIZE
        val totalPages = ceilDiv(totalCount.toInt(), pageSize).coerceAtLeast(page)
        if (rawItems.isEmpty() && isUnfilteredCatalog && totalCount == 0L) {
            throw SiteException.ParseError("音声列表为空且无分页信息，API 可能已改版", siteId = SITE_ID)
        }
        val hasMore = page < totalPages
        return FeedPage(
            items = items,
            nextPage = if (hasMore) page + 1 else null,
            hasMore = hasMore,
            totalPages = totalPages,
            totalCount = totalCount.toInt().takeIf { it > 0 },
            title = feedTitle(request),
            fromCache = false,
        )
    }

    private suspend fun loadAllDirectoryEntries(section: String): List<DirectoryEntry> {
        directoryCache.get(section)?.let { return it }
        val path = when (section) {
            Asmr100QueryBuilder.DIR_TAGS -> "/api/tags/"
            Asmr100QueryBuilder.DIR_VAS -> "/api/vas/"
            Asmr100QueryBuilder.DIR_CIRCLES -> "/api/circles/"
            else -> return emptyList()
        }
        val text = getApiJson("$API_BASE$path")
        val array = parseJsonArray(text)
        val parsed = when (section) {
            Asmr100QueryBuilder.DIR_TAGS -> Asmr100Parsers.parseTagsDirectory(array)
            Asmr100QueryBuilder.DIR_VAS -> Asmr100Parsers.parseVasDirectory(array)
            Asmr100QueryBuilder.DIR_CIRCLES -> Asmr100Parsers.parseCirclesDirectory(array)
            else -> emptyList()
        }
        if (parsed.isNotEmpty()) {
            directoryCache.put(section, parsed)
        }
        return parsed
    }

    private suspend fun loadRelatedWorks(
        currentWorkId: String,
        primaryVa: String?,
        circleName: String?,
    ): List<MediaItem> {
        val keyword = primaryVa?.let(Asmr100QueryBuilder::sanitizeDslValue)?.let { "\$va:$it\$" }
            ?: circleName?.let(Asmr100QueryBuilder::sanitizeDslValue)?.let { "\$circle:$it\$" }
            ?: return emptyList()
        val body = Asmr100QueryBuilder.searchRequestBody(
            keyword = keyword,
            page = 1,
            order = "dl_count",
            sort = "desc",
            pageSize = Asmr100QueryBuilder.RELATED_PAGE_SIZE,
        ).toString()
        val responseText = suspendRunCatching {
            postApiJson("/api/search/", body, allowCache = true)
        }.getOrNull() ?: return emptyList()
        val works = runCatching { parseJsonObject(responseText).jsonArrayField("works") }.getOrNull()
            ?: return emptyList()
        return works.mapNotNull { it as? JsonObject }
            .mapNotNull { node ->
                val item = Asmr100Parsers.workItemFromJson(node) ?: return@mapNotNull null
                if (item.id.equals(currentWorkId, ignoreCase = true)) return@mapNotNull null
                node.intField("id")?.let { numericId ->
                    workNumericIdCache.put(item.id.uppercase(Locale.ROOT), numericId)
                }
                item
            }
            .distinctBy { it.id }
    }

    private suspend fun resolveNumericWorkId(workId: String): Int? {
        val normalizedId = workId.uppercase(Locale.ROOT)
        workNumericIdCache.get(normalizedId)?.let { return it }

        // RJ / BJ / VJ 号 → 数字 id：搜索接口对完整作品号精确命中（实测 BJ/VJ 的数字 id 与字面数字不同）。
        val body = searchRequestBody(
            keyword = normalizedId,
            page = 1,
            order = "release",
            sort = "desc",
        ).toString()
        var lastError: SiteException? = null
        var anySuccessful = false
        for (host in API_BASE_CANDIDATES) {
            try {
                val response = http.execute(
                    SiteHttpRequest(
                        url = "$host/api/search/",
                        siteId = SITE_ID,
                        method = SiteHttpMethod.POST,
                        kind = SiteRequestKind.API,
                        headers = mapOf("Content-Type" to "application/json"),
                        body = body.encodeToByteArray(),
                        allowCache = true,
                    ),
                )
                if (!response.isSuccessful) {
                    lastError = toSiteException(response)
                    if (response.code == 429 && rateLimitBackoffMs > 0L) {
                        delay(computeRetryDelayMs(response.retryAfterSeconds))
                    }
                    continue
                }
                val text = response.bodyText()
                if (!looksLikeJson(text)) {
                    lastError = SiteException.ParseError("音声搜索节点 $host 返回了非 JSON 内容", siteId = SITE_ID)
                    continue
                }
                anySuccessful = true
                val root = Json.parseToJsonElement(text).jsonObject
                val works = root.jsonArrayField("works") ?: continue
                val nodes = works.mapNotNull { it as? JsonObject }
                val match = nodes.firstOrNull { node ->
                    node.stringField("source_id")?.equals(normalizedId, ignoreCase = true) == true
                }
                match?.intField("id")?.let { resolved ->
                    workNumericIdCache.put(normalizedId, resolved)
                    return resolved
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (se: SiteException) {
                lastError = se
            } catch (io: IOException) {
                lastError = SiteException.Network("音声索引请求失败：${io.message.orEmpty()}", siteId = SITE_ID, cause = io)
            } catch (error: Exception) {
                lastError = SiteException.ParseError("音声索引解析失败：${error.message.orEmpty()}", siteId = SITE_ID, cause = error)
            }
        }
        if (!anySuccessful && lastError != null) throw lastError
        return null
    }

    private fun resolveRandomSeed(request: FeedRequest, page: Int): Int {
        val effectiveSort = Asmr100QueryBuilder.resolveEffectiveSort(request)
        if (effectiveSort != FeedSort.RANDOM && request.section != Asmr100QueryBuilder.SECTION_RANDOM) {
            return lastRandomSeed
        }
        if (page <= 1) {
            lastRandomSeed = randomSeedProvider().coerceIn(1, 999_999)
        }
        return lastRandomSeed
    }

    // ---- transport ----

    private suspend fun getApiJson(url: String): String {
        var lastError: SiteException? = null
        for (host in API_BASE_CANDIDATES) {
            val target = if (host == API_BASE) url else url.replaceFirst(API_BASE, host)
            try {
                val response = http.execute(
                    SiteHttpRequest(
                        url = target,
                        siteId = SITE_ID,
                        method = SiteHttpMethod.GET,
                        kind = SiteRequestKind.API,
                        allowCache = true,
                    ),
                )
                if (response.isSuccessful) {
                    val text = response.bodyText()
                    if (looksLikeJson(text)) return text
                    RavenLog.w(
                        "Asmr100",
                        "non-JSON API response from $target: ${text.take(160)}",
                    )
                    lastError = SiteException.ParseError(
                        "音声 API 节点 $host 返回了非 JSON 内容",
                        siteId = SITE_ID,
                    )
                    continue
                }
                lastError = toSiteException(response)
                if (response.code == 401 || response.code == 404) throw lastError
                if (response.code == 429 && rateLimitBackoffMs > 0L) {
                    delay(computeRetryDelayMs(response.retryAfterSeconds))
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (se: SiteException) {
                if (se is SiteException.NotFound || se is SiteException.AuthRequired) throw se
                lastError = se
            } catch (io: IOException) {
                lastError = SiteException.Network(
                    "音声 API 请求失败：${io.message.orEmpty()}",
                    siteId = SITE_ID,
                    cause = io,
                )
            }
        }
        throw lastError ?: SiteException.Network("音声 API 全部节点不可用", siteId = SITE_ID)
    }

    private suspend fun postApiJson(
        path: String,
        body: String,
        allowCache: Boolean,
    ): String {
        var lastError: SiteException? = null
        for (host in API_BASE_CANDIDATES) {
            try {
                val response = http.execute(
                    SiteHttpRequest(
                        url = "$host$path",
                        siteId = SITE_ID,
                        method = SiteHttpMethod.POST,
                        kind = SiteRequestKind.API,
                        headers = mapOf("Content-Type" to "application/json"),
                        body = body.encodeToByteArray(),
                        allowCache = allowCache,
                    ),
                )
                if (response.isSuccessful) {
                    val text = response.bodyText()
                    if (looksLikeJson(text)) return text
                    RavenLog.w(
                        "Asmr100",
                        "non-JSON POST response from $host$path: ${text.take(160)}",
                    )
                    lastError = SiteException.ParseError(
                        "音声 API 节点 $host 返回了非 JSON 内容",
                        siteId = SITE_ID,
                    )
                    continue
                }
                lastError = toSiteException(response)
                if (response.code == 401 || response.code == 404) throw lastError
                if (response.code == 429 && rateLimitBackoffMs > 0L) {
                    delay(computeRetryDelayMs(response.retryAfterSeconds))
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (se: SiteException) {
                if (se is SiteException.NotFound || se is SiteException.AuthRequired) throw se
                lastError = se
            } catch (io: IOException) {
                lastError = SiteException.Network(
                    "音声 API 请求失败：${io.message.orEmpty()}",
                    siteId = SITE_ID,
                    cause = io,
                )
            }
        }
        throw lastError ?: SiteException.Network("音声 API 全部节点不可用", siteId = SITE_ID)
    }

    private fun computeRetryDelayMs(retryAfterSeconds: Long?): Long {
        if (rateLimitBackoffMs <= 0L) return 0L
        val retryMs = retryAfterSeconds?.takeIf { it > 0L }?.times(1_000L)
        return (retryMs ?: rateLimitBackoffMs).coerceAtMost(MAX_RETRY_DELAY_MS)
    }

    private fun toSiteException(response: SiteHttpResponse): SiteException = when (response.code) {
        401 -> SiteException.AuthRequired(
            message = if (asmrAuthProvider.hasBearerToken()) {
                "ASMR Online 登录状态已失效，请重新登录 (HTTP 401)"
            } else {
                "该接口需要登录 ASMR Online 账号后访问 (HTTP 401)"
            },
            siteId = SITE_ID,
        )
        429 -> SiteException.RateLimited(
            retryAfterSeconds = response.retryAfterSeconds,
            message = "音声 API 限流，请稍后重试 (HTTP 429)",
            siteId = SITE_ID,
        )
        403 -> SiteException.Forbidden(isChallenge = false, message = "访问被拒绝 (HTTP 403)", siteId = SITE_ID)
        404 -> SiteException.NotFound("目标内容不存在 (HTTP 404)", siteId = SITE_ID)
        else -> SiteException.Network("音声 API 请求失败：HTTP ${response.code}", siteId = SITE_ID)
    }

    private fun parseJsonObject(text: String): JsonObject =
        try {
            Json.parseToJsonElement(text).jsonObject
        } catch (error: IllegalArgumentException) {
            RavenLog.w("Asmr100", "invalid JSON object payload: ${text.take(300)}")
            throw SiteException.ParseError("音声 API 响应不是合法 JSON", siteId = SITE_ID, cause = error)
        }

    private fun parseJsonArray(text: String): JsonArray =
        try {
            Json.parseToJsonElement(text).jsonArray
        } catch (error: IllegalArgumentException) {
            RavenLog.w("Asmr100", "invalid JSON array payload: ${text.take(300)}")
            throw SiteException.ParseError("音声目录 API 响应不是合法 JSON 数组", siteId = SITE_ID, cause = error)
        }

    /** 音轨树根：对象包装成单元素列表，数组直接展开为根节点列表。 */
    private fun parseJsonNodes(text: String): List<JsonObject> =
        try {
            when (val element = Json.parseToJsonElement(text)) {
                is JsonObject -> listOf(element)
                is JsonArray -> element.mapNotNull { it as? JsonObject }
                else -> emptyList()
            }
        } catch (error: IllegalArgumentException) {
            RavenLog.w("Asmr100", "invalid JSON payload: ${text.take(300)}")
            throw SiteException.ParseError("音声 API 响应不是合法 JSON", siteId = SITE_ID, cause = error)
        }

    // ---- statics (backward-compatible API surface) ----

    companion object {
        val SITE_ID: SiteId = Asmr100QueryBuilder.SITE_ID
        const val BASE_URL: String = Asmr100QueryBuilder.BASE_URL
        const val API_BASE: String = Asmr100QueryBuilder.API_BASE
        val API_BASE_CANDIDATES: List<String> = Asmr100QueryBuilder.API_BASE_CANDIDATES
        const val EXTRA_API_ID: String = Asmr100Parsers.EXTRA_API_ID
        const val PAGE_SIZE: Int = Asmr100QueryBuilder.PAGE_SIZE
        val DESCRIPTOR: SiteDescriptor = Asmr100QueryBuilder.DESCRIPTOR

        private const val WORK_ID_CACHE_TTL_MS: Long = 30 * 60 * 1_000L
        private const val DIRECTORY_CACHE_TTL_MS: Long = 10 * 60 * 1_000L
        private const val MAX_RETRY_DELAY_MS: Long = 10_000L

        fun orderSortFor(sort: FeedSort): Pair<String, String> =
            Asmr100QueryBuilder.orderSortFor(sort)

        fun resolveFeedUrl(request: FeedRequest, apiBase: String = API_BASE): String =
            Asmr100QueryBuilder.resolveFeedUrl(request, apiBase)

        fun searchRequestBody(keyword: String, page: Int, order: String, sort: String): JsonObject =
            Asmr100QueryBuilder.searchRequestBody(keyword = keyword, page = page, order = order, sort = sort)

        fun extractWorkId(raw: String): String? =
            Asmr100Parsers.extractWorkId(raw)

        fun flattenAudioTracks(rootNodes: List<JsonObject>): List<VideoStream> =
            Asmr100Parsers.flattenAudioTracks(rootNodes)

        fun audioMimeHint(extension: String): String? =
            Asmr100Parsers.audioMimeHint(extension)

        fun feedTitle(request: FeedRequest): String =
            Asmr100QueryBuilder.feedTitle(request)

        fun looksLikeJson(text: String): Boolean =
            Asmr100Parsers.looksLikeJson(text)

        private fun ceilDiv(value: Int, divisor: Int): Int =
            if (value <= 0 || divisor <= 0) 1 else (value + divisor - 1) / divisor
    }
}
