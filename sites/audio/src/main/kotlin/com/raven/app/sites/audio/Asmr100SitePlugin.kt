package com.raven.app.sites.audio

import com.raven.app.core.common.ContentFilter
import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSection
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
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SiteHttpMethod
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteRequestKind
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.VideoSource
import com.raven.app.core.sitespi.suspendRunCatching
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.IOException

/**
 * ASMR Online（`www.asmr-100.com`）— 同人音声聚合站。
 *
 * 前端是 Vue/Quasar SPA（无 SSR HTML），全部数据来自 REST API（`api.asmr-200.com`，
 * 备用 `api.asmr-300.com` / `api.asmr.one`）。核心接口（2026-11 实测）：
 * - 列表 `GET /api/works?order=release&sort=desc&page=N&pageSize=24`
 * - 搜索 `POST /api/search/` JSON `{keyword, order, sort, page, pageSize, ...}`
 *   （keyword 传完整 RJ 号可精确命中单一作品）
 * - 详情 `GET /api/work/{numericId}`（只收数字 id，RJ 号需经搜索换算）
 * - 音轨树 `GET /api/tracks/{numericId}?v=2`（folder/audio 树，audio 节点带
 *   `mediaStreamUrl` / `mediaDownloadUrl` / `duration` / `size`）
 * - 音频直链无需 Referer，支持 Range（`audio/mpeg`, HTTP 200）。
 *
 * 音声作品复用 [VideoSource] 承载：流的 URL 即音频文件，播放层按 `MediaKind.AUDIO`
 * 自动分流到音声播放页（后台播放 + 底部迷你栏）。
 */
class Asmr100SitePlugin(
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
            val filters = if (excludeTags.isEmpty()) {
                AdvancedSearchFilters()
            } else {
                AdvancedSearchFilters(excludeTags = excludeTags)
            }
            val latestRequest = FeedRequest(
                siteId = SITE_ID,
                section = "latest",
                sort = FeedSort.NEWEST,
                advancedFilters = filters,
            )
            val popularRequest = FeedRequest(
                siteId = SITE_ID,
                section = "popular",
                sort = FeedSort.POPULAR,
                advancedFilters = filters,
            )
            val latestDeferred = async { loadFeed(latestRequest) }
            val popularDeferred = async { suspendRunCatching { loadFeed(popularRequest) }.getOrNull() }
            val latestPage = latestDeferred.await()
            val popularPage = popularDeferred.await()
            val sections = buildList {
                if (popularPage != null && popularPage.items.isNotEmpty()) {
                    add(
                        FeedSection(
                            id = "top-popular",
                            title = "人气音声",
                            items = popularPage.items.take(10),
                            seeAllRequest = popularRequest,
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
            HomeFeed(
                siteId = SITE_ID,
                heroItems = (popularPage?.items.orEmpty() + latestPage.items)
                    .distinctBy { it.id }
                    .take(5),
                sections = sections,
                primaryFeedPage = latestPage,
                fromCache = latestPage.fromCache,
            )
        }

        override suspend fun loadFeed(request: FeedRequest): FeedPage {
            val page = request.page.coerceAtLeast(1)
            val query = request.query?.trim().orEmpty()
            val effectiveSort = if (request.sort == FeedSort.DEFAULT && request.section == "popular") {
                FeedSort.POPULAR
            } else {
                request.sort
            }
            val (order, sort) = orderSortFor(effectiveSort)
            val responseText = if (query.isNotEmpty()) {
                postSearch(
                    keyword = query,
                    page = page,
                    order = order,
                    sort = sort,
                )
            } else {
                getApiJson(resolveFeedUrl(request))
            }
            val root = parseJsonObject(responseText)
            val works = root.jsonArrayField("works")
                ?: throw SiteException.ParseError("音声列表缺少 works 数组，API 可能已改版", siteId = SITE_ID)
            val rawItems = works.mapNotNull { node -> node as? JsonObject }.mapNotNull(::workItemFromJson)
                .distinctBy { it.id }
            val excludes = request.advancedFilters.excludeTags
            val items = if (excludes.isEmpty()) {
                rawItems
            } else {
                rawItems.filter { item -> ContentFilter.isAllowed(item, excludes) }
            }
            val totalCount = root.jsonObjectField("pagination")?.longField("totalCount") ?: 0L
            val totalPages = ceilDiv(totalCount.toInt(), PAGE_SIZE).coerceAtLeast(page)
            if (rawItems.isEmpty() && query.isEmpty() && totalCount == 0L) {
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

        override fun supportedSorts(request: FeedRequest): List<FeedSort> = when {
            !request.query.isNullOrBlank() -> listOf(FeedSort.NEWEST, FeedSort.POPULAR)
            else -> descriptor.feedSorts
        }
    }

    override val searchSource: SearchSource = object : SearchSource {
        override suspend fun search(request: FeedRequest): FeedPage = feedSource.loadFeed(request)
        override val supportedScopes: Set<SearchScope> = setOf(SearchScope.ALL)
    }

    override val videoSource: VideoSource = object : VideoSource {
        override suspend fun loadVideoDetail(url: String): VideoDetail {
            val workId = extractWorkId(url)
                ?: throw SiteException.ParseError("无法识别音声作品地址：$url", siteId = SITE_ID)
            val numericId = resolveNumericWorkId(workId)
                ?: throw SiteException.ParseError(
                    "未在 ASMR Online 索引中找到 $workId，可能已下架",
                    siteId = SITE_ID,
                )
            val workJson = parseJsonObject(getApiJson("$API_BASE/api/work/$numericId"))
            // 音轨树根节点可能是对象（单根 folder）也可能是数组（多根，含 bonus 图片文件夹）。
            val tracksNodes = parseJsonNodes(getApiJson("$API_BASE/api/tracks/$numericId?v=2"))
            val streams = flattenAudioTracks(tracksNodes)
            if (streams.isEmpty()) {
                throw SiteException.ParseError("作品没有可播放的音轨，可能已下架或为空", siteId = SITE_ID)
            }
            val item = workItemFromJson(workJson)
                ?.copy(
                    id = workId,
                    url = "$BASE_URL/work/$workId",
                    extra = mapOf(EXTRA_API_ID to numericId.toString()),
                )
                ?: MediaItem(
                    siteId = SITE_ID,
                    id = workId,
                    url = "$BASE_URL/work/$workId",
                    kind = MediaKind.AUDIO,
                    title = "音声 $workId",
                    extra = mapOf(EXTRA_API_ID to numericId.toString()),
                )
            return VideoDetail(
                item = item,
                streams = streams,
                tags = item.tags,
                authors = voiceActorsFrom(workJson),
            )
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

        override fun resolve(url: String): ResolvedLink? {
            if (!canHandle(url)) return null
            extractWorkId(url)?.let { workId ->
                return ResolvedLink.Audio(
                    siteId = SITE_ID,
                    id = workId,
                    canonicalUrl = "$BASE_URL/work/$workId",
                )
            }
            val uri = UrlSanitizer.parseUriOrNull(url) ?: return null
            if (uri.rawPath.orEmpty().removeSuffix("/").endsWith("/works")) {
                val keyword = parseQuery(uri.rawQuery.orEmpty())["keyword"]?.takeIf { it.isNotBlank() }
                return ResolvedLink.Feed(
                    FeedRequest(
                        siteId = SITE_ID,
                        query = keyword,
                        section = "latest",
                        sort = FeedSort.NEWEST,
                    ),
                )
            }
            return null
        }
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
                    // 节点返回了 HTML（CDN 挑战页/错误页）：换下一个 API 节点。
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
                if (response.code == 404) throw lastError
                if (response.code == 429 && rateLimitBackoffMs > 0L) {
                    kotlinx.coroutines.delay(rateLimitBackoffMs)
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (se: SiteException) {
                if (se is SiteException.NotFound) throw se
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

    private suspend fun postSearch(
        keyword: String,
        page: Int,
        order: String,
        sort: String,
    ): String {
        val body = searchRequestBody(keyword = keyword, page = page, order = order, sort = sort).toString()
        var lastError: SiteException? = null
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
                        allowCache = false,
                    ),
                )
                if (response.isSuccessful) {
                    val text = response.bodyText()
                    if (looksLikeJson(text)) return text
                    RavenLog.w(
                        "Asmr100",
                        "non-JSON search response from $host: ${text.take(160)}",
                    )
                    lastError = SiteException.ParseError(
                        "音声搜索节点 $host 返回了非 JSON 内容",
                        siteId = SITE_ID,
                    )
                    continue
                }
                lastError = toSiteException(response)
                if (response.code == 404) throw lastError
                if (response.code == 429 && rateLimitBackoffMs > 0L) {
                    kotlinx.coroutines.delay(rateLimitBackoffMs)
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (se: SiteException) {
                if (se is SiteException.NotFound) throw se
                lastError = se
            } catch (io: IOException) {
                lastError = SiteException.Network(
                    "音声搜索请求失败：${io.message.orEmpty()}",
                    siteId = SITE_ID,
                    cause = io,
                )
            }
        }
        throw lastError ?: SiteException.Network("音声搜索 API 全部节点不可用", siteId = SITE_ID)
    }

    private fun toSiteException(response: SiteHttpResponse): SiteException = when (response.code) {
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
            RavenLog.w("Asmr100", "invalid JSON payload: ${text.take(300)}")
            throw SiteException.ParseError("音声 API 响应不是合法 JSON", siteId = SITE_ID, cause = error)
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

    // ---- parsing helpers ----

    private fun workItemFromJson(node: JsonObject): MediaItem? {
        val numericId = node.intField("id") ?: return null
        val title = node.stringField("title")?.let(HtmlUrlCleaner::cleanText).orEmpty()
        if (title.isBlank()) return null
        val sourceId = node.stringField("source_id").orEmpty()
        val workId = if (sourceId.startsWith("RJ", ignoreCase = true)) {
            sourceId.uppercase()
        } else {
            sourceId.takeIf { it.isNotBlank() } ?: "RJ$numericId"
        }
        val circleName = node.stringField("name")?.let(HtmlUrlCleaner::cleanText).orEmpty()
        val cover = node.stringField("thumbnailCoverUrl")
            ?: node.stringField("mainCoverUrl").orEmpty()
        val release = node.stringField("release").orEmpty()
        val rate = node.stringField("rate_average_2dp")?.toFloatOrNull()?.takeIf { it in 0f..5f }
        val dlCount = node.longField("dl_count")
        val duration = node.longField("duration")?.toInt()?.takeIf { it > 0 }
        val tags = parseWorkTags(node.arrayField("tags"))
        return MediaItem(
            siteId = SITE_ID,
            id = workId,
            url = "$BASE_URL/work/$workId",
            kind = MediaKind.AUDIO,
            title = title,
            coverUrl = cover,
            durationSeconds = duration,
            views = dlCount,
            rating = rate,
            dateLabel = release.takeIf { it.isNotBlank() },
            author = circleName.takeIf { it.isNotBlank() }
                ?.let { AuthorRef(id = it, name = it, role = "社团") },
            tags = tags,
            extra = mapOf(EXTRA_API_ID to numericId.toString()),
        )
    }

    private fun parseWorkTags(rawTags: JsonArray?): List<TagRef> {
        if (rawTags == null || rawTags.isEmpty()) return emptyList()
        val result = ArrayList<TagRef>()
        val seen = HashSet<String>()
        for (tagNode in rawTags) {
            val tagObj = tagNode as? JsonObject ?: continue
            val rawName = tagObj.stringField("name")?.let(HtmlUrlCleaner::cleanText)?.takeIf { it.isNotBlank() }
            val i18n = tagObj.jsonObjectField("i18n")
            val zhCn = i18n?.i18nName("zh-cn")
            val zhTw = i18n?.i18nName("zh-tw")
            val enUs = i18n?.i18nName("en-us")
            val jaJp = i18n?.i18nName("ja-jp")

            val primarySlug = rawName ?: zhCn ?: zhTw ?: enUs ?: jaJp ?: continue
            val primaryLabel = zhCn ?: zhTw ?: rawName ?: enUs ?: jaJp ?: primarySlug
            if (seen.add(primarySlug.lowercase())) {
                result.add(TagRef(slug = primarySlug, label = primaryLabel, namespace = "tag"))
            }
            for (alt in listOfNotNull(zhCn, zhTw, enUs, jaJp)) {
                val key = alt.lowercase()
                if (key == primarySlug.lowercase() || key == primaryLabel.lowercase()) continue
                if (seen.add(key)) {
                    result.add(TagRef(slug = alt, label = alt, namespace = "tag"))
                }
            }
        }
        return result
    }

    private fun JsonObject.i18nName(localeKey: String): String? {
        val node = this[localeKey] ?: return null
        val raw = when (node) {
            is JsonObject -> node.stringField("name")
            is JsonPrimitive -> node.content
            else -> null
        }
        return raw?.let(HtmlUrlCleaner::cleanText)?.takeIf { it.isNotBlank() }
    }

    private fun voiceActorsFrom(workJson: JsonObject): List<AuthorRef> =
        (workJson.arrayField("vas") ?: emptyList()).mapNotNull { vaNode ->
            (vaNode as? JsonObject)?.stringField("name")?.let(HtmlUrlCleaner::cleanText)
                ?.takeIf { it.isNotBlank() }
                ?.let { AuthorRef(id = it, name = it, role = "CV") }
        }.distinctBy { it.id }

    private suspend fun resolveNumericWorkId(workId: String): Int? {
        // RJ 号 → 数字 id：搜索接口对完整 RJ 号精确命中（实测 total=1）。
        val body = searchRequestBody(
            keyword = workId,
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
                        kotlinx.coroutines.delay(rateLimitBackoffMs)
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
                    node.stringField("source_id")?.equals(workId, ignoreCase = true) == true
                }
                match?.intField("id")?.let { return it }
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

    private fun feedTitle(request: FeedRequest): String = Companion.feedTitle(request)

    // ---- statics ----

    companion object {
        val SITE_ID: SiteId = SiteId.ASMR100
        const val BASE_URL: String = "https://www.asmr-100.com"
        const val API_BASE: String = "https://api.asmr-200.com"

        /** API 节点顺序即故障切换顺序（与官网 JS 内置备用域名一致）。 */
        val API_BASE_CANDIDATES: List<String> = listOf(
            "https://api.asmr-200.com",
            "https://api.asmr-300.com",
            "https://api.asmr.one",
        )

        /** [MediaItem.extra] 内保存的数字 API id（`/api/work/`、`/api/tracks/` 只认数字）。 */
        const val EXTRA_API_ID: String = "apiId"

        /** 列表每页数量；与官网默认 24 一致。 */
        const val PAGE_SIZE: Int = 24

        val DESCRIPTOR: SiteDescriptor = SiteDescriptor(
            id = SITE_ID,
            displayName = "ASMR Online",
            shortName = "ASMR100",
            primaryKind = MediaKind.AUDIO,
            supportedKinds = setOf(MediaKind.AUDIO),
            defaultHost = "www.asmr-100.com",
            mirrorHosts = listOf("asmr-100.com"),
            capabilities = setOf(
                SiteCapability.FEED,
                SiteCapability.EXPLORE,
                SiteCapability.SEARCH,
                SiteCapability.TAGS,
                SiteCapability.AUTHORS,
                SiteCapability.LISTING_TAGS,
            ),
            accessNote = "数据来自 ASMR Online 公开 API，播放为直连音频流",
            feedSorts = listOf(FeedSort.NEWEST, FeedSort.OLDEST, FeedSort.POPULAR, FeedSort.RATING),
            sections = listOf(
                SiteSectionSpec("latest", "最新音声", defaultSort = FeedSort.NEWEST),
                SiteSectionSpec("popular", "人气音声", defaultSort = FeedSort.POPULAR),
            ),
            searchScopes = listOf(SearchScope.ALL),
            networkProfile = SiteNetworkProfile(
                userAgent = SiteNetworkProfile.DEFAULT_MOBILE_UA,
                referer = "$BASE_URL/",
                apiBase = API_BASE,
                apiHosts = setOf(
                    "api.asmr-200.com",
                    "api.asmr-300.com",
                    "api.asmr-100.com",
                    "api.asmr.one",
                ),
                mediaDomains = setOf("kiko-play-niptan.one"),
            ),
        )

        /** API 排序参数映射 `(order, sort)`，来自官网 JS 的排序选项表。 */
        fun orderSortFor(sort: FeedSort): Pair<String, String> = when (sort) {
            FeedSort.POPULAR, FeedSort.VIEWS -> "dl_count" to "desc"
            FeedSort.RATING -> "rate_average_2dp" to "desc"
            FeedSort.TRENDING -> "rating" to "desc"
            FeedSort.OLDEST -> "release" to "asc"
            FeedSort.RANDOM -> "random" to "desc"
            else -> "release" to "desc"
        }

        fun resolveFeedUrl(request: FeedRequest, apiBase: String = API_BASE): String {
            val page = request.page.coerceAtLeast(1)
            val (order, sort) = orderSortFor(request.sort)
            return "$apiBase/api/works?order=$order&sort=$sort&page=$page&pageSize=$PAGE_SIZE"
        }

        fun searchRequestBody(keyword: String, page: Int, order: String, sort: String): JsonObject =
            buildJsonObject {
                put("keyword", keyword)
                put("order", order)
                put("sort", sort)
                put("page", page)
                put("pageSize", PAGE_SIZE)
                put("subtitle", JsonNull)
                put("localSubtitledWorks", JsonArray(emptyList()))
                put("includeTranslationWorks", true)
                put("withPlaylistStatus", false)
            }

        fun extractWorkId(raw: String): String? {
            if (raw.isBlank()) return null
            val candidate = if (raw.startsWith("/")) "${BASE_URL.trimEnd('/')}$raw" else raw.trim()
            val uri = UrlSanitizer.parseUriOrNull(candidate) ?: return null
            val host = uri.host?.lowercase() ?: return null
            if (!DESCRIPTOR.matchesHost(host)) return null
            val path = uri.rawPath.orEmpty()
            workPathRegex.find(path)?.let { return it.groupValues[1].uppercase() }
            val last = path.trimEnd('/').substringAfterLast('/')
            if (workIdOnlyRegex.containsMatchIn(last)) return last.uppercase()
            return null
        }

        /**
         * 展开音轨树：folder 节点递归，audio 节点收集为 [VideoStream]。
         * 同一文件常有 MP3/WAV 双格式，按「去扩展名标题」去重并优先 MP3，避免播放列表翻倍。
         */
        fun flattenAudioTracks(rootNodes: List<JsonObject>): List<VideoStream> {
            data class Track(
                val label: String,
                val folderGroup: String,
                val stem: String,
                val url: String,
                val extension: String,
                val order: Int,
            )

            val formatFolderNames = setOf("mp3", "wav", "flac", "m4a", "ogg", "opus", "aac", "audio", "lossless")
            val collected = mutableListOf<Track>()
            var order = 0

            fun normalizeFolderGroup(folderPath: String): String {
                if (folderPath.isBlank()) return ""
                val segments = folderPath.split('/').map { it.trim() }.filter { it.isNotEmpty() }
                val trimmed = if (segments.isNotEmpty() && segments.last().lowercase() in formatFolderNames) {
                    segments.dropLast(1)
                } else {
                    segments
                }
                return trimmed.joinToString("/")
            }

            fun walk(node: JsonObject, folderPath: String) {
                val type = node.stringField("type").orEmpty()
                val title = node.stringField("title")?.let(HtmlUrlCleaner::cleanText).orEmpty()
                when (type) {
                    "folder" -> {
                        val children = node.arrayField("children") ?: return
                        val nextPath = if (folderPath.isBlank()) title else "$folderPath/$title"
                        children.forEach { child -> (child as? JsonObject)?.let { walk(it, nextPath) } }
                    }
                    "audio" -> {
                        val streamUrl = node.stringField("mediaStreamUrl")
                            ?.takeIf { it.startsWith("http", ignoreCase = true) } ?: return
                        val extension = streamUrl.substringBefore('?')
                            .substringAfterLast('.', "")
                            .lowercase()
                            .takeIf { it.length in 1..5 } ?: ""
                        // 去扩展名的标题作为 MP3/WAV 双格式去重键，同时保留不同内容目录（如 SE有 / SE無）的同名音轨。
                        val stem = if (extension.isNotBlank() &&
                            title.endsWith(".$extension", ignoreCase = true)
                        ) {
                            title.dropLast(extension.length + 1)
                        } else {
                            title
                        }
                        collected += Track(
                            label = if (folderPath.isBlank()) title else "$folderPath · $title",
                            folderGroup = normalizeFolderGroup(folderPath),
                            stem = stem,
                            url = streamUrl,
                            extension = extension,
                            order = order++,
                        )
                    }
                }
            }
            rootNodes.forEach { walk(it, "") }

            val extensionPriority = listOf("mp3", "m4a", "flac", "wav", "ogg")
            val best = collected.groupBy { it.folderGroup to it.stem }.map { (_, group) ->
                group.minByOrNull { track ->
                    val idx = extensionPriority.indexOf(track.extension)
                    if (idx >= 0) idx else extensionPriority.size
                } ?: group.first()
            }
            return best.sortedBy { it.order }.map { track ->
                VideoStream(
                    quality = track.extension.uppercase().ifBlank { "AUDIO" },
                    label = track.label,
                    url = track.url,
                    isHls = false,
                    mimeTypeHint = audioMimeHint(track.extension),
                )
            }
        }

        fun audioMimeHint(extension: String): String? = when (extension.lowercase()) {
            "mp3" -> "audio/mpeg"
            "wav" -> "audio/wav"
            "flac" -> "audio/flac"
            "m4a" -> "audio/mp4"
            "ogg", "opus" -> "audio/ogg"
            else -> null
        }

        fun feedTitle(request: FeedRequest): String {
            request.query?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
            return if (request.section == "popular" || request.sort == FeedSort.POPULAR) "人气音声" else "最新音声"
        }

        private fun ceilDiv(value: Int, divisor: Int): Int =
            if (value <= 0 || divisor <= 0) 1 else (value + divisor - 1) / divisor

        private val workPathRegex = Regex("/work/(RJ\\d+)/?", RegexOption.IGNORE_CASE)
        private val workIdOnlyRegex = Regex("^RJ\\d+$", RegexOption.IGNORE_CASE)

        /** CDN 挑战页/Express 错误页都长得像 HTML；真正的 API 响应总是以对象或数组开头。 */
        fun looksLikeJson(text: String): Boolean {
            val trimmed = text.trimStart()
            return trimmed.startsWith("{") || trimmed.startsWith("[")
        }
    }
}

private fun JsonObject.stringField(name: String): String? =
    (this[name] as? JsonPrimitive)?.content

private fun JsonObject.intField(name: String): Int? =
    (this[name] as? JsonPrimitive)?.intOrNull

private fun JsonObject.longField(name: String): Long? =
    (this[name] as? JsonPrimitive)?.longOrNull

private fun JsonObject.arrayField(name: String): JsonArray? =
    this[name] as? JsonArray

private fun JsonObject.jsonArrayField(name: String): JsonArray? =
    this[name] as? JsonArray

private fun JsonObject.jsonObjectField(name: String): JsonObject? =
    this[name] as? JsonObject

private fun parseQuery(rawQuery: String): Map<String, String> {
    if (rawQuery.isBlank()) return emptyMap()
    val result = LinkedHashMap<String, String>()
    rawQuery.split('&').forEach { part ->
        if (part.isEmpty()) return@forEach
        val eq = part.indexOf('=')
        val key = HtmlUrlCleaner.decodeUrlComponent(if (eq >= 0) part.substring(0, eq) else part)
        val value = if (eq >= 0) HtmlUrlCleaner.decodeUrlComponent(part.substring(eq + 1)) else ""
        if (key.isNotEmpty()) result[key] = value
    }
    return result
}
