package com.raven.app.sites.comic

import com.raven.app.core.model.AdvancedFilterField
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSection
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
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
import com.raven.app.core.sitespi.DualLanguageMerger
import com.raven.app.core.sitespi.DualMergeStrategy
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.GallerySource
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.LruCache
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRequestKind
import com.raven.app.core.sitespi.StreamSlice
import com.raven.app.sites.comic.HitomiProtocol.MAX_INDEX_BYTES
import com.raven.app.sites.comic.HitomiProtocol.VALID_FACET_FIELDS
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Hitomi (`SiteId.HITOMI`) plugin reading public binary `.nozomi` indexes via HTTP 206 Range requests,
 * 464-byte SHA-256 disk B-Tree keyword search, regex-only `gg.js` routing (ZERO JS evaluation),
 * and `galleries/<id>.js` JSON metadata.
 */
class HitomiSitePlugin(
    private val httpClient: HttpClientAdapter,
    private val clockMs: () -> Long = System::currentTimeMillis,
) : SitePlugin {

    override val descriptor: SiteDescriptor = DESCRIPTOR

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val parser = HitomiParser(descriptor, json)
    private val routingMutex = Mutex()
    private val routingCache = LruCache<String, RoutingConfig>(
        maxEntries = 1,
        ttlMs = GG_ROUTING_TTL_MS,
        clockMs = clockMs,
    )
    private val detailCache = LruCache<String, JsonObject>(maxEntries = 32, clockMs = clockMs)
    private val searchCache = LruCache<String, HitomiSearchPage>(
        maxEntries = 8,
        ttlMs = SEARCH_CACHE_TTL_MS,
        clockMs = clockMs,
    )

    override val feedSource: FeedSource = object : FeedSource {
        override suspend fun loadHome(language: ComicLanguage): HomeFeed {
            val page = loadFeed(
                FeedRequest(
                    siteId = SiteId.HITOMI,
                    section = "latest",
                    language = language,
                    page = 1,
                ),
            )
            val popular = runCatching {
                loadFeed(
                    FeedRequest(
                        siteId = SiteId.HITOMI,
                        section = "popular_today",
                        sort = FeedSort.POPULAR,
                        language = language,
                        page = 1,
                    ),
                )
            }.onFailure { if (it is CancellationException) throw it }.getOrNull()
                ?.takeIf { it.items.isNotEmpty() }
                ?: runCatching {
                    loadFeed(
                        FeedRequest(
                            siteId = SiteId.HITOMI,
                            section = "popular",
                            sort = FeedSort.POPULAR,
                            language = language,
                            page = 1,
                        ),
                    )
                }.onFailure { if (it is CancellationException) throw it }.getOrNull()

            val sections = buildList {
                if (popular != null && popular.items.isNotEmpty()) {
                    add(
                        FeedSection(
                            id = "popular_today",
                            title = popular.title ?: "今日热门",
                            items = popular.items,
                            seeAllRequest = FeedRequest(
                                siteId = SiteId.HITOMI,
                                section = "popular_today",
                                sort = FeedSort.POPULAR,
                                language = language,
                            ),
                            isRanked = true,
                        ),
                    )
                }
            }
            return HomeFeed(
                siteId = SiteId.HITOMI,
                heroItems = popular?.items?.take(6).orEmpty(),
                sections = sections,
                primaryFeedPage = page,
            )
        }

        override suspend fun loadFeed(request: FeedRequest): FeedPage = executeFeed(request)

        override fun supportedSorts(request: FeedRequest): List<FeedSort> =
            if (isPopularSection(request)) listOf(FeedSort.POPULAR)
            else listOf(FeedSort.NEWEST, FeedSort.OLDEST, FeedSort.POPULAR)
    }

    override val searchSource: SearchSource = object : SearchSource {
        override suspend fun search(request: FeedRequest): FeedPage {
            val excludeTags = if (supportsExcludeTags(request.scope)) request.advancedFilters.excludeTags else emptyList()
            return executeFeed(request, excludeTags)
        }

        override val supportedScopes: Set<SearchScope> = setOf(
            SearchScope.ALL,
            SearchScope.TAG,
            SearchScope.AUTHOR,
            SearchScope.CHARACTER,
        )

        override val supportedFilters: Set<AdvancedFilterField> = SUPPORTED_FILTERS

        override val supportsExcludeTags: Boolean = true

        override fun supportedSearchSorts(scope: SearchScope): List<FeedSort> =
            listOf(FeedSort.NEWEST, FeedSort.OLDEST, FeedSort.POPULAR)
    }

    override val gallerySource: GallerySource = object : GallerySource {
        override suspend fun loadGalleryDetail(url: String): GalleryDetail = coroutineScope {
            val id = extractGalleryId(url) ?: extractPageIdentity(url)?.first
                ?: throw SiteException.ParseError("无法识别 Hitomi 画廊地址：$url", siteId = SiteId.HITOMI)
            val info = fetchGalleryInfo(id, forceRefresh = false)
            val routing = fetchRouting(forceRefresh = false)
            val relatedIds = parser.extractRelatedIds(info, selfId = id, limit = MAX_RELATED_ITEMS)
            val related = if (relatedIds.isNotEmpty()) {
                val permits = Semaphore(CONCURRENT_METADATA_PERMITS)
                relatedIds.map { relatedId ->
                    async {
                        permits.withPermit {
                            runCatching {
                                parseGalleryDetail(
                                    fetchGalleryInfo(relatedId.toString(), forceRefresh = false),
                                    routing,
                                ).item
                            }.onFailure { if (it is CancellationException) throw it }.getOrNull()
                        }
                    }
                }.awaitAll().filterNotNull()
            } else {
                emptyList()
            }
            parser.parseGalleryDetail(info, routing, related)
        }

        override suspend fun loadGalleryPage(
            detail: GalleryDetail,
            pageIndex: Int,
            forceReload: Boolean,
        ): GalleryPage {
            if (pageIndex !in 1..detail.pageCount) {
                throw SiteException.NotFound("页码超出范围：$pageIndex / ${detail.pageCount}", siteId = SiteId.HITOMI)
            }
            if (!forceReload) {
                detail.pages.firstOrNull { it.index == pageIndex && it.imageUrl.isNotBlank() }?.let { return it }
            }
            return resolvePageImage(
                pageUrl = "${descriptor.baseUrl}/reader/${detail.item.id}.html#$pageIndex",
                preferOriginal = false,
                forceReload = forceReload,
            )
        }

        override suspend fun resolvePageImage(
            pageUrl: String,
            preferOriginal: Boolean,
            forceReload: Boolean,
        ): GalleryPage {
            val (id, page) = extractPageIdentity(pageUrl)
                ?: throw SiteException.ParseError("无法识别 Hitomi 页码：$pageUrl", siteId = SiteId.HITOMI)
            val reloadQuery = ComicUrl.parse(pageUrl)?.queryParameter("reload") == "1"
            val refresh = forceReload || reloadQuery
            val info = fetchGalleryInfo(id, forceRefresh = refresh)
            val routing = fetchRouting(forceRefresh = refresh)
            return parsePageImage(info, page, routing)
        }
    }

    override val linkResolver: LinkResolver = object : LinkResolver {
        override fun canHandle(url: String): Boolean {
            val parsed = ComicUrl.parse(url) ?: return false
            return descriptor.matchesHost(parsed.host)
        }

        override fun canonicalize(url: String): String? {
            val parsed = ComicUrl.parse(url)?.takeIf { descriptor.matchesHost(it.host) } ?: return null
            extractGalleryId(url)?.let { id ->
                return "${descriptor.baseUrl}/galleries/$id.html"
            }
            extractPageIdentity(url)?.let { (id, page) ->
                return "${descriptor.baseUrl}/reader/$id.html#$page"
            }
            return ComicUrl.parseStrictHttps("${descriptor.baseUrl}${parsed.encodedPath}")
                ?.withQuery(parsed.queryParams)
                ?.withFragment(null)
                ?.toString()
        }

        override fun resolve(url: String): ResolvedLink? {
            val parsed = ComicUrl.parse(url)?.takeIf { descriptor.matchesHost(it.host) } ?: return null
            extractGalleryId(url)?.let { id ->
                return ResolvedLink.Gallery(
                    siteId = SiteId.HITOMI,
                    id = id,
                    canonicalUrl = "${descriptor.baseUrl}/galleries/$id.html",
                )
            }
            extractPageIdentity(url)?.let { (id, page) ->
                return ResolvedLink.Gallery(
                    siteId = SiteId.HITOMI,
                    id = id,
                    canonicalUrl = "${descriptor.baseUrl}/reader/$id.html#$page",
                    pageIndex = page,
                )
            }
            parsed.queryParameter("query")?.takeIf { it.isNotBlank() }?.let { query ->
                return ResolvedLink.Feed(
                    FeedRequest(siteId = SiteId.HITOMI, query = query, scope = SearchScope.ALL),
                )
            }
            parser.resolveFacetLink(parsed)?.let { return ResolvedLink.Feed(it) }
            return null
        }
    }

    // -------------------------------------------------------------------------
    // Core Feed, Range Paging & B-Tree Search
    // -------------------------------------------------------------------------

    private suspend fun executeFeed(request: FeedRequest, excludeTags: List<String> = emptyList()): FeedPage = coroutineScope {
        if (request.page !in 1..MAX_PAGE) {
            throw SiteException.ParseError("页码无效：${request.page}", siteId = SiteId.HITOMI)
        }
        val query = buildQuery(request, excludeTags)
        val popular = isPopularRequest(request)
        val popularPeriod = resolvePopularPeriod(request)
        val oldest = !popular && request.sort == FeedSort.OLDEST
        val languages = request.language.languageKeys()
        val terms = if (query.isBlank()) emptyList() else parseTerms(query)
        val singlePositiveFacet = terms.singleOrNull()?.takeIf { !it.excluded && it.value.contains(':') }?.value

        val pageIds: List<Int>
        val totalPages: Int?
        var totalCount: Int? = null
        var nextCursor: String? = null
        var hasMore: Boolean

        if (query.isBlank() && languages.size > 1 && !oldest) {
            val merged = mergeDualLanguageNozomi(request, popular, popularPeriod)
            pageIds = merged.items
            nextCursor = merged.nextCursor
            hasMore = merged.hasMore
            totalPages = null
        } else if ((languages.isEmpty() && (query.isBlank() || singlePositiveFacet != null)) ||
            (query.isBlank() && languages.size == 1)
        ) {
            val facet = languages.singleOrNull()?.let { "language:$it" } ?: singlePositiveFacet.orEmpty()
            val url = HitomiProtocol.nozomiUrl(facet, popular, popularPeriod)
            if (oldest) {
                val probe = fetchBinary(url = url, offset = 0L, length = 4, allowMissing = true)
                val totalBytes = probe.totalBytes
                val totalIds = totalBytes / 4L
                val computedTotalPages = ((totalIds + PAGE_SIZE - 1) / PAGE_SIZE).toInt().coerceAtLeast(1)
                val endByte = totalBytes - (request.page - 1L) * PAGE_BYTES
                pageIds = if (totalBytes <= 0L || endByte <= 0L) {
                    emptyList()
                } else {
                    val startByte = maxOf(0L, endByte - PAGE_BYTES)
                    val sliceLen = (endByte - startByte).toInt()
                    val payload = fetchBinary(url = url, offset = startByte, length = sliceLen, allowMissing = true)
                    decodeNozomiIds(payload.bytes).asReversed()
                }
                totalPages = computedTotalPages
                hasMore = request.page < computedTotalPages && pageIds.isNotEmpty()
            } else {
                val offset = (request.page - 1L) * PAGE_BYTES
                val payload = fetchBinary(
                    url = url,
                    offset = offset,
                    length = PAGE_BYTES,
                    allowMissing = true,
                )
                pageIds = decodeNozomiIds(payload.bytes)
                val totalIds = payload.totalBytes / 4L
                val computedTotalPages = ((totalIds + PAGE_SIZE - 1) / PAGE_SIZE).toInt().coerceAtLeast(1)
                totalPages = computedTotalPages
                hasMore = request.page < computedTotalPages && pageIds.isNotEmpty()
            }
        } else {
            val result = executeSearch(query, terms, request, popular, oldest, popularPeriod)
            pageIds = result.ids
            totalCount = result.totalCount
            val computedTotalPages = ((result.totalCount + PAGE_SIZE - 1) / PAGE_SIZE).coerceAtLeast(1)
            totalPages = computedTotalPages
            hasMore = request.page < computedTotalPages && pageIds.isNotEmpty()
        }

        val routing = fetchRouting(forceRefresh = false)
        val permits = Semaphore(CONCURRENT_METADATA_PERMITS)
        val cards = pageIds.map { id ->
            async {
                permits.withPermit {
                    try {
                        parseGalleryDetail(fetchGalleryInfo(id.toString(), forceRefresh = false), routing).item
                    } catch (_: SiteException.NotFound) {
                        null
                    } catch (_: SiteException.Forbidden) {
                        null
                    }
                }
            }
        }.awaitAll().filterNotNull()

        FeedPage(
            items = cards,
            nextPage = if (hasMore) request.page + 1 else null,
            nextCursor = nextCursor,
            hasMore = hasMore,
            totalCount = totalCount,
            totalPages = totalPages,
            title = feedHeading(request),
        )
    }

    private suspend fun mergeDualLanguageNozomi(
        request: FeedRequest,
        popular: Boolean,
        popularPeriod: String = "year",
    ): com.raven.app.core.sitespi.MergedPage<Int> {
        val strategy = if (popular) DualMergeStrategy.INTERLEAVED else DualMergeStrategy.DESCENDING_NUMERIC_ID

        suspend fun fetchNozomiPage(lang: String, page: Int): StreamSlice<Int> {
            val offset = (page - 1L) * PAGE_BYTES
            val payload = fetchBinary(
                url = HitomiProtocol.nozomiUrl("language:$lang", popular, popularPeriod),
                offset = offset,
                length = PAGE_BYTES,
                allowMissing = true,
            )
            val ids = decodeNozomiIds(payload.bytes)
            val totalIds = payload.totalBytes / 4L
            val hasNext = (page.toLong() * PAGE_SIZE) < totalIds && ids.isNotEmpty()
            return StreamSlice(items = ids, hasNext = hasNext)
        }

        return DualLanguageMerger.merge(
            cursorRaw = request.cursor,
            pageSize = PAGE_SIZE,
            strategy = strategy,
            idOf = { it.toString() },
            fetchStreamA = { p -> fetchNozomiPage("chinese", p) },
            fetchStreamB = { p -> fetchNozomiPage("japanese", p) },
        )
    }

    private suspend fun executeSearch(
        query: String,
        terms: List<SearchTerm>,
        request: FeedRequest,
        popular: Boolean,
        oldest: Boolean,
        popularPeriod: String,
    ): HitomiSearchPage {
        val offset = (request.page - 1) * PAGE_SIZE
        val cacheKey = "$query|$popular|$popularPeriod|$oldest|${request.language.name}"
        if (terms.isNotEmpty() && terms.all { it.excluded }) {
            return searchCache.getOrPutSuspend("$cacheKey|${request.page}") {
                executeExclusionSearch(terms, request.language, offset, popular, oldest, popularPeriod)
            }
        }

        val allIds = executeSearchIds(cacheKey, terms, popular, request.language, oldest, popularPeriod)
        val ids = if (offset < allIds.size) allIds.subList(offset, minOf(offset + PAGE_SIZE, allIds.size)) else emptyList()
        return HitomiSearchPage(ids, allIds.size)
    }

    private suspend fun executeExclusionSearch(
        terms: List<SearchTerm>,
        language: ComicLanguage,
        offset: Int,
        popular: Boolean,
        oldest: Boolean,
        popularPeriod: String,
    ): HitomiSearchPage {
        val excluded = HashSet<Int>()
        for (term in terms) {
            currentCoroutineContext().ensureActive()
            excluded.addAll(searchTermIds(term))
        }

        val languageIndexes = language.languageKeys().map { lang ->
            val bytes = fetchBinary(nozomiUrl("language:$lang", popular = false), allowMissing = true).bytes
            HitomiProtocol.sortedNozomiIds(bytes)
        }
        if (languageIndexes.isNotEmpty() && languageIndexes.all { it.isEmpty() }) return HitomiSearchPage(emptyList())

        val orderedIndex = if (popular || languageIndexes.isEmpty()) {
            fetchBinary(HitomiProtocol.nozomiUrl("", popular, popularPeriod)).bytes
        } else {
            null
        }
        return pageHitomiExclusions(orderedIndex, languageIndexes, excluded, offset, PAGE_SIZE, oldest)
    }

    private suspend fun executeSearchIds(
        cacheKey: String,
        terms: List<SearchTerm>,
        popular: Boolean,
        language: ComicLanguage,
        oldest: Boolean,
        popularPeriod: String,
    ): List<Int> {
        searchCache.get(cacheKey)?.let { return it.ids }

        var included: Set<Int>? = null
        val excluded = HashSet<Int>()

        // Evaluate positive terms first to short-circuit empty intersections early
        for (term in terms.sortedBy { it.excluded }) {
            currentCoroutineContext().ensureActive()
            val ids = searchTermIds(term)
            if (term.excluded) {
                excluded.addAll(ids)
            } else {
                included = if (included == null) ids.toHashSet() else included.intersect(ids.toHashSet())
                if (included.isEmpty()) return emptyList()
            }
        }

        val languages = language.languageKeys()
        if (languages.isNotEmpty()) {
            val baseCandidates = included
            included = buildSet {
                for (lang in languages) {
                    val langBytes = fetchBinary(nozomiUrl("language:$lang", popular = false), allowMissing = true).bytes
                    if (baseCandidates == null) {
                        addAll(decodeNozomiIds(langBytes))
                    } else {
                        addAll(orderedMatches(langBytes, baseCandidates))
                    }
                }
            }
            if (included.isEmpty()) return emptyList()
        }

        val candidates = included
        val finalIds = if (popular || candidates == null) {
            val bytes = fetchBinary(HitomiProtocol.nozomiUrl("", popular, popularPeriod)).bytes
            val matches = HitomiProtocol.orderedMatches(bytes, candidates, excluded)
            if (oldest) matches.asReversed() else matches
        } else {
            val matches = candidates.filterNotTo(ArrayList(), excluded::contains)
            if (oldest) matches.sort() else matches.sortDescending()
            matches
        }
        if (finalIds.size <= MAX_CACHED_SEARCH_RESULTS) {
            searchCache.put(cacheKey, HitomiSearchPage(finalIds))
        }
        return finalIds
    }

    private suspend fun searchTermIds(term: SearchTerm): List<Int> = if (term.value.contains(':')) {
        decodeNozomiIds(fetchBinary(nozomiUrl(term.value, popular = false), allowMissing = true).bytes)
    } else {
        lookupWordInBTree(term.value)
    }

    internal suspend fun lookupWordInBTree(term: String): List<Int> {
        val version = fetchBinary("$CDN_BASE/galleriesindex/version").bytes
            .toString(Charsets.UTF_8).trim()
        if (!INDEX_VERSION_REGEX.matches(version)) {
            throw SiteException.ParseError("Hitomi 搜索索引版本无效：$version", siteId = SiteId.HITOMI)
        }
        val base = "$CDN_BASE/galleriesindex/galleries.$version"
        val key = sha256Prefix4(term)
        var address = 0L
        val visited = HashSet<Long>()

        repeat(MAX_BTREE_DEPTH) {
            currentCoroutineContext().ensureActive()
            if (!visited.add(address)) {
                throw SiteException.ParseError("Hitomi 搜索索引出现循环，请稍后重试", siteId = SiteId.HITOMI)
            }
            val nodeBytes = fetchBinary("$base.index", offset = address, length = BTREE_NODE_BYTES).bytes
            val node = parseBTreeNode(nodeBytes)

            var idx = 0
            while (idx < node.keys.size && compareUnsignedBytes(key, node.keys[idx]) > 0) {
                idx++
            }
            if (idx < node.keys.size && compareUnsignedBytes(key, node.keys[idx]) == 0) {
                val (dataOffset, dataLength) = node.data[idx]
                val dataBytes = fetchBinary("$base.data", offset = dataOffset, length = dataLength).bytes
                if (dataBytes.size < 4) {
                    throw SiteException.ParseError("Hitomi 搜索结果不完整", siteId = SiteId.HITOMI)
                }
                val count = ByteBuffer.wrap(dataBytes).order(ByteOrder.BIG_ENDIAN).int.toLong()
                if (count < 0L || count * 4L + 4L != dataBytes.size.toLong()) {
                    throw SiteException.ParseError("Hitomi 搜索结果长度校验失败", siteId = SiteId.HITOMI)
                }
                return decodeNozomiIds(dataBytes.copyOfRange(4, dataBytes.size))
            }
            val nextChild = node.children.getOrNull(idx) ?: 0L
            if (nextChild == 0L) return emptyList()
            address = nextChild
        }

        throw SiteException.ParseError("Hitomi 搜索索引层级超出上限", siteId = SiteId.HITOMI)
    }

    // -------------------------------------------------------------------------
    // Network & Caching Helpers
    // -------------------------------------------------------------------------

    internal data class BinaryPayload(val bytes: ByteArray, val totalBytes: Long)

    private suspend fun fetchBinary(
        url: String,
        offset: Long? = null,
        length: Int = 0,
        allowMissing: Boolean = false,
        forceRefresh: Boolean = false,
    ): BinaryPayload {
        val maxBytes = if (offset != null) length else MAX_INDEX_BYTES
        if (maxBytes !in 1..MAX_INDEX_BYTES || (offset != null && offset !in 0L..MAX_RANGE_OFFSET)) {
            throw SiteException.ParseError("Hitomi 索引请求范围无效", siteId = SiteId.HITOMI)
        }
        val rangeHeader = offset?.let { "bytes=$it-${it + length - 1}" }
        val response = try {
            httpClient.getBytes(
                url = url,
                siteId = SiteId.HITOMI,
                kind = SiteRequestKind.API,
                rangeHeader = rangeHeader,
                allowCache = !forceRefresh && rangeHeader == null,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: SiteException) {
            throw e
        } catch (e: Exception) {
            throw SiteException.Network(
                message = "Hitomi 网络请求失败：${e.message ?: "未知错误"}",
                siteId = SiteId.HITOMI,
                cause = e,
            )
        }

        if (allowMissing && response.code in setOf(404, 416)) {
            return BinaryPayload(ByteArray(0), 0L)
        }
        when (response.code) {
            429 -> throw SiteException.RateLimited(
                retryAfterSeconds = response.retryAfterSeconds,
                message = "Hitomi 请求频率已受限，请稍后重试",
                siteId = SiteId.HITOMI,
            )
            403 -> throw SiteException.Forbidden(
                message = "Hitomi 暂时拒绝访问，请检查网络或重试此页",
                siteId = SiteId.HITOMI,
            )
            404 -> throw SiteException.NotFound(
                message = "Hitomi 画廊或索引不存在，请刷新后重试",
                siteId = SiteId.HITOMI,
            )
        }
        if (!response.isSuccessful) {
            throw SiteException.Network("Hitomi 读取失败：HTTP ${response.code}", siteId = SiteId.HITOMI)
        }

        val bytes = response.body
        if (bytes.size > maxBytes) {
            throw SiteException.ParseError("Hitomi 索引过大，请使用更具体的查询", siteId = SiteId.HITOMI)
        }

        val contentRangeMatch = response.contentRange?.let { CONTENT_RANGE_REGEX.matchEntire(it.trim()) }
        if (offset != null) {
            val rangeStart = contentRangeMatch?.groupValues?.get(1)?.toLongOrNull()
            val rangeEnd = contentRangeMatch?.groupValues?.get(2)?.toLongOrNull()
            val rangeTotal = contentRangeMatch?.groupValues?.get(3)?.toLongOrNull()
            if (response.code != 206 || rangeStart != offset || rangeEnd == null || rangeTotal == null) {
                throw SiteException.ParseError("Hitomi 服务器未返回正确索引分段（需 HTTP 206）", siteId = SiteId.HITOMI)
            }
            val expectedLen = rangeEnd - offset + 1L
            if (bytes.size.toLong() != expectedLen) {
                throw SiteException.ParseError("Hitomi 索引分段长度不完整", siteId = SiteId.HITOMI)
            }
            return BinaryPayload(bytes, rangeTotal)
        }

        val totalBytes = contentRangeMatch?.groupValues?.get(3)?.toLongOrNull() ?: bytes.size.toLong()
        return BinaryPayload(bytes, totalBytes)
    }

    private suspend fun fetchRouting(forceRefresh: Boolean): RoutingConfig = routingMutex.withLock {
        if (!forceRefresh) {
            routingCache.get(ROUTING_CACHE_KEY)?.let { return@withLock it }
        }
        val script = fetchBinary("$CDN_BASE/gg.js", forceRefresh = forceRefresh).bytes.toString(Charsets.UTF_8)
        val parsed = parseGgRouting(script)
        routingCache.put(ROUTING_CACHE_KEY, parsed)
        parsed
    }

    private suspend fun fetchGalleryInfo(id: String, forceRefresh: Boolean): JsonObject {
        if (!forceRefresh) {
            detailCache.get(id)?.let { return it }
        }
        val script = fetchBinary("$CDN_BASE/galleries/$id.js", forceRefresh = forceRefresh).bytes.toString(Charsets.UTF_8)
        val parsed = parseGalleryInfoScript(script, id)
        detailCache.put(id, parsed)
        return parsed
    }

    // -------------------------------------------------------------------------
    // Pure Protocol Parsers (Exposed Internal/Public for Direct Testing)
    // -------------------------------------------------------------------------

    data class RoutingConfig(
        val prefix: String,
        val defaultServer: Int,
        val overrides: Map<Int, Int>,
    ) {
        fun bucket(hash: String): Int {
            if (!SHA256_HASH_REGEX.matches(hash)) {
                throw SiteException.ParseError("Hitomi 图片散列无效：$hash", siteId = SiteId.HITOMI)
            }
            val hex = hash.takeLast(1) + hash.takeLast(3).take(2)
            return hex.toInt(16)
        }

        fun imageUrl(hash: String): String {
            val b = bucket(hash)
            val server = 1 + (overrides[b] ?: defaultServer)
            return "https://w$server.gold-usergeneratedcontent.net/$prefix$b/$hash.webp"
        }

        fun thumbUrl(hash: String): String {
            val b = bucket(hash)
            val serverChar = ('a'.code + (overrides[b] ?: defaultServer)).toChar()
            val dir1 = hash.takeLast(1)
            val dir2 = hash.takeLast(3).take(2)
            return "https://${serverChar}tn.gold-usergeneratedcontent.net/webpbigtn/$dir1/$dir2/$hash.webp"
        }
    }

    data class BTreeNode(
        val keys: List<ByteArray>,
        val data: List<Pair<Long, Int>>,
        val children: List<Long>,
    )

    data class SearchTerm(
        val excluded: Boolean,
        val value: String,
    )

    internal fun parseGalleryInfoScript(script: String, expectedId: String): JsonObject =
        parser.parseGalleryInfoScript(script, expectedId)

    internal fun parseGalleryDetail(obj: JsonObject, routing: RoutingConfig): GalleryDetail =
        parser.parseGalleryDetail(obj, routing)

    internal fun parsePageImage(obj: JsonObject, page: Int, routing: RoutingConfig): GalleryPage =
        parser.parsePageImage(obj, page, routing)

    internal fun buildQuery(request: FeedRequest, excludeTags: List<String>): String {
        val raw = request.query?.trim().orEmpty()
        val categoryValue = request.category?.trim()?.takeIf { it.isNotEmpty() }
            ?: request.section?.takeIf { it in CATEGORIES }
            ?: request.advancedFilters.category?.trim()?.takeIf { it.isNotEmpty() }
        val parts = mutableListOf<String>()
        if (categoryValue != null) {
            parts.add("type:${categoryValue.lowercase().replace(' ', '_')}")
        }
        if (raw.isNotEmpty()) {
            val formatted = when (request.scope) {
                SearchScope.AUTHOR -> if (raw.contains(':')) raw else "artist:${raw.replace(' ', '_')}"
                SearchScope.CHARACTER -> if (raw.contains(':')) raw else "character:${raw.replace(' ', '_')}"
                SearchScope.TAG -> if (raw.contains(':')) raw else "tag:${raw.replace(' ', '_')}"
                SearchScope.ALL -> raw
            }
            parts.add(formatted)
        }
        request.advancedFilters.includeTags
            .mapNotNull { formatHitomiTerm(it, exclude = false) }
            .forEach(parts::add)

        excludeTags.mapNotNull { formatHitomiTerm(it, exclude = true) }.forEach(parts::add)
        return parts.distinct().joinToString(" ")
    }

    private fun formatHitomiTerm(raw: String, exclude: Boolean): String? {
        val cleaned = raw.trim()
            .let { if (exclude) it.removePrefix("-").trim() else it }
            .replace("\"", "")
        if (cleaned.isEmpty() || cleaned.contains('/') || cleaned.contains('#')) return null
        val prefix = if (exclude) "-" else ""
        val colonIdx = cleaned.indexOf(':')
        if (colonIdx > 0 && colonIdx < cleaned.lastIndex) {
            val field = cleaned.substring(0, colonIdx).trim().lowercase()
            val value = cleaned.substring(colonIdx + 1).trim()
                .replace(HITOMI_TERM_SEPARATOR_REGEX, "_")
                .trim('_')
            if (value.isEmpty()) return null
            return if (field in VALID_FACET_FIELDS) {
                "$prefix$field:$value"
            } else {
                "$prefix$value"
            }
        }
        val normalized = cleaned.replace(HITOMI_TERM_SEPARATOR_REGEX, "_").trim('_')
        if (normalized.isEmpty()) return null
        return "$prefix$normalized"
    }

    private fun isPopularSection(request: FeedRequest): Boolean =
        request.section?.lowercase() in POPULAR_SECTION_PERIODS

    private fun isPopularRequest(request: FeedRequest): Boolean =
        isPopularSection(request) || request.sort == FeedSort.POPULAR

    private fun resolvePopularPeriod(request: FeedRequest): String =
        POPULAR_SECTION_PERIODS[request.section?.lowercase()] ?: "year"

    private fun feedHeading(request: FeedRequest): String {
        val category = request.category
        val section = request.section
        val query = request.query
        return when {
            section.equals("popular_today", ignoreCase = true) -> "今日热门"
            section.equals("popular_week", ignoreCase = true) -> "本周热门"
            section.equals("popular_month", ignoreCase = true) -> "本月热门"
            section.equals("popular", ignoreCase = true) -> "年度热门"
            !category.isNullOrBlank() -> CATEGORIES[category.lowercase()] ?: category
            section != null && section in CATEGORIES -> CATEGORIES[section] ?: section
            !query.isNullOrBlank() -> query
            else -> "最新画廊"
        }
    }

    private fun extractGalleryId(raw: String): String? {
        val parsed = ComicUrl.parse(raw)?.takeIf { descriptor.matchesHost(it.host) } ?: return null
        val match = GALLERY_PATH_REGEX.matchEntire(parsed.encodedPath) ?: return null
        return match.groupValues.drop(1).firstOrNull { it.isNotBlank() }
    }

    private fun extractPageIdentity(raw: String): Pair<String, Int>? {
        val parsed = ComicUrl.parse(raw)?.takeIf { descriptor.matchesHost(it.host) } ?: return null
        val id = READER_PATH_REGEX.matchEntire(parsed.encodedPath)?.groupValues?.get(1) ?: return null
        val page = parsed.fragment?.toIntOrNull()?.takeIf { it > 0 } ?: return null
        return id to page
    }

    companion object {
        const val CDN_BASE: String = "https://ltn.gold-usergeneratedcontent.net"
        const val PAGE_SIZE: Int = 12
        const val PAGE_BYTES: Int = PAGE_SIZE * 4
        const val BTREE_NODE_BYTES: Int = 464

        private const val ROUTING_CACHE_KEY = "gg"
        private const val GG_ROUTING_TTL_MS = 10 * 60 * 1000L
        private const val SEARCH_CACHE_TTL_MS = 3 * 60 * 1000L
        private const val MAX_CACHED_SEARCH_RESULTS = 50_000
        private const val MAX_RANGE_OFFSET = 1_000_000_000_000L
        private const val MAX_BTREE_DEPTH = 16
        private const val MAX_PAGE = 1_000_000
        private const val CONCURRENT_METADATA_PERMITS = 3
        private const val MAX_RELATED_ITEMS = 6

        private val CONTENT_RANGE_REGEX = Regex("""bytes (\d+)-(\d+)/(\d+)""")
        private val INDEX_VERSION_REGEX = Regex("""^[0-9]{1,24}$""")
        private val SHA256_HASH_REGEX = Regex("""^[0-9a-f]{64}$""")
        private val GALLERY_PATH_REGEX = Regex("""^/(?:galleries/(\d+)|(?:doujinshi|manga|cg|gamecg|artistcg|imageset)/[^/]+-(\d+))\.html$""")
        private val READER_PATH_REGEX = Regex("""^/reader/(\d+)\.html$""")
        private val HITOMI_TERM_SEPARATOR_REGEX = Regex("[_\\-\\s]+")

        private val POPULAR_SECTION_PERIODS: Map<String, String> = mapOf(
            "popular_today" to "today",
            "popular_week" to "week",
            "popular_month" to "month",
            "popular" to "year",
        )

        val CATEGORIES: LinkedHashMap<String, String> = linkedMapOf(
            "doujinshi" to "同人志",
            "manga" to "漫画",
            "artistcg" to "画师 CG",
            "gamecg" to "游戏 CG",
            "imageset" to "图集",
        )

        val SUPPORTED_FILTERS: Set<AdvancedFilterField> = setOf(
            AdvancedFilterField.INCLUDE_TAGS,
            AdvancedFilterField.EXCLUDE_TAGS,
            AdvancedFilterField.CATEGORY,
            AdvancedFilterField.LANGUAGE,
        )

        val DESCRIPTOR: SiteDescriptor = SiteDescriptor(
            id = SiteId.HITOMI,
            displayName = "Hitomi",
            shortName = "Hitomi",
            primaryKind = MediaKind.COMIC,
            supportedKinds = setOf(MediaKind.COMIC),
            defaultHost = "hitomi.la",
            capabilities = setOf(
                SiteCapability.FEED,
                SiteCapability.EXPLORE,
                SiteCapability.SEARCH,
                SiteCapability.ADVANCED_SEARCH,
                SiteCapability.TAGS,
                SiteCapability.AUTHORS,
                SiteCapability.CHARACTERS,
                SiteCapability.RELATED,
                SiteCapability.LANGUAGE_FILTER,
                SiteCapability.LISTING_TAGS,
                SiteCapability.SERVER_EXCLUDE_TAGS,
            ),
            feedSorts = listOf(FeedSort.NEWEST, FeedSort.OLDEST, FeedSort.POPULAR),
            sections = buildList {
                add(SiteSectionSpec(id = "latest", title = "最新画廊", defaultSort = FeedSort.NEWEST))
                add(SiteSectionSpec(id = "popular_today", title = "今日热门", defaultSort = FeedSort.POPULAR))
                add(SiteSectionSpec(id = "popular_week", title = "本周热门", defaultSort = FeedSort.POPULAR))
                add(SiteSectionSpec(id = "popular_month", title = "本月热门", defaultSort = FeedSort.POPULAR))
                add(SiteSectionSpec(id = "popular", title = "年度热门", defaultSort = FeedSort.POPULAR))
                CATEGORIES.forEach { (key, label) ->
                    add(SiteSectionSpec(id = key, title = label, category = key, defaultSort = FeedSort.NEWEST))
                }
            },
            searchScopes = listOf(SearchScope.ALL, SearchScope.TAG, SearchScope.AUTHOR, SearchScope.CHARACTER),
            supportedFilters = SUPPORTED_FILTERS,
            networkProfile = SiteNetworkProfile(
                userAgent = SiteNetworkProfile.RAVEN_API_UA,
                referer = "https://hitomi.la/",
                mediaReferer = "https://hitomi.la/",
                apiBase = CDN_BASE,
                apiHosts = setOf("ltn.gold-usergeneratedcontent.net"),
                mediaDomains = setOf("gold-usergeneratedcontent.net"),
            ),
        )

        fun parseGgRouting(script: String): RoutingConfig = HitomiProtocol.parseGgRouting(script)

        fun decodeNozomiIds(bytes: ByteArray): List<Int> = HitomiProtocol.decodeNozomiIds(bytes)

        fun orderedMatches(bytes: ByteArray, matches: Set<Int>): List<Int> =
            HitomiProtocol.orderedMatches(bytes, matches)

        fun parseBTreeNode(bytes: ByteArray): BTreeNode = HitomiProtocol.parseBTreeNode(bytes)

        fun compareUnsignedBytes(left: ByteArray, right: ByteArray): Int =
            HitomiProtocol.compareUnsignedBytes(left, right)

        fun sha256Prefix4(term: String): ByteArray = HitomiProtocol.sha256Prefix4(term)

        fun parseTerms(query: String): List<SearchTerm> = HitomiProtocol.parseTerms(query)

        fun nozomiUrl(facet: String, popular: Boolean = false): String = HitomiProtocol.nozomiUrl(facet, popular)
    }
}
