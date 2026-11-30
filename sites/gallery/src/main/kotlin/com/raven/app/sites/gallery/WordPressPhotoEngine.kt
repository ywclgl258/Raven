package com.raven.app.sites.gallery

import com.raven.app.core.common.log.LogRedactor
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.CommentItem
import com.raven.app.core.model.DirectoryEntry
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSection
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.HomeFeed
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.sitespi.DirectorySource
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.GallerySource
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.LruCache
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.SiteRequestKind
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.jsoup.Jsoup
import org.jsoup.nodes.Document

/**
 * Unified declarative scraping engine for all 5 photo/gallery archives (`4khd`, `everia`, `4kup`,
 * `galleryepic`, `cosplaytele`).
 *
 * Centralizes HTTP document fetching, Cloudflare challenge detection, feed/search routing,
 * lazy-load + `srcset` + `<a href>` image extraction, ad/icon filtering, WP/custom metadata,
 * related galleries & comments extraction, content-page LRU caching, and stateless
 * `#flatIndex-contentPage-offset` addressing with 4-page drift tolerance.
 */
class WordPressPhotoEngine(
    val config: PhotoSiteConfig,
    private val httpClient: HttpClientAdapter,
    cacheCapacity: Int = 32,
) : FeedSource, GallerySource, SearchSource, LinkResolver {

    val descriptor: SiteDescriptor get() = config.descriptor
    private val siteId get() = descriptor.id
    private val routes = WordPressPhotoRoutes(config)
    private val cardParser = WordPressPhotoCardParser(config, routes)
    private val detailParser = WordPressPhotoDetailParser(config, routes)

    /** Caches decoded image lists per `(canonicalUrl, contentPage)` to avoid redundant page fetches while reading. */
    private val contentPageCache = LruCache<String, List<String>>(maxEntries = cacheCapacity)
    private val contentThumbCache = LruCache<String, List<String?>>(maxEntries = cacheCapacity)

    val optionalDirectorySource: DirectorySource? = config.directoryConfig?.let { dirConfig ->
        object : DirectorySource {
            override suspend fun loadDirectory(
                section: String,
                page: Int,
                query: String?,
            ): List<DirectoryEntry> = loadDirectoryEntries(dirConfig, section, page, query)

            override fun directorySections(): List<SiteSectionSpec> = dirConfig.sections
        }
    }

    // ---- SearchSource capabilities ----

    override val supportedScopes: Set<SearchScope>
        get() = descriptor.searchScopes.toSet()

    override val isDirectorySearch: Boolean
        get() = config.directoryConfig?.isDirectorySearch == true

    override fun isDirectorySearch(scope: SearchScope): Boolean =
        isDirectorySearch && scope == SearchScope.ALL

    override fun supportedSearchSorts(scope: SearchScope): List<FeedSort> =
        supportedSorts(FeedRequest(siteId = siteId, query = "search", scope = scope))

    // ---- FeedSource ----

    override fun supportedSorts(request: FeedRequest): List<FeedSort> =
        config.sortsForRequest?.invoke(request) ?: descriptor.feedSorts

    override suspend fun loadHome(language: ComicLanguage): HomeFeed {
        val primary = loadFeed(
            FeedRequest(
                siteId = siteId,
                section = "latest",
                sort = FeedSort.NEWEST,
                language = language,
                page = 1,
            ),
        )
        return HomeFeed(
            siteId = siteId,
            heroItems = primary.items.take(5),
            sections = listOf(
                FeedSection(
                    id = "latest",
                    title = "最新写真",
                    subtitle = "刚发布的写真",
                    items = primary.items,
                    seeAllRequest = FeedRequest(siteId = siteId, section = "latest", page = 1),
                ),
            ),
            primaryFeedPage = primary,
            fromCache = primary.fromCache,
        )
    }

    override suspend fun loadFeed(request: FeedRequest): FeedPage {
        val page = request.page.coerceAtLeast(1)
        val url = resolveFeedUrl(request)
        val (doc, fromCache) = fetchDocument(url)
        return parseFeedDocument(doc, request.copy(page = page), fromCache)
    }

    override suspend fun search(request: FeedRequest): FeedPage {
        val page = request.page.coerceAtLeast(1)
        val normalized = request.copy(
            siteId = siteId,
            page = page,
            query = request.query?.trim(),
        )
        val trimmedQuery = normalized.query.orEmpty()
        val dirConfig = config.directoryConfig
        val useDirectorySearch = dirConfig != null && dirConfig.isDirectorySearch && (
            normalized.scope == SearchScope.ALL ||
                (
                    config.routeScheme is PhotoRouteScheme.GalleryEpicRoutes &&
                        normalized.scope == SearchScope.AUTHOR &&
                        trimmedQuery.isNotBlank() &&
                        !POSITIVE_NUMERIC_REGEX.matches(trimmedQuery)
                    )
            )
        if (useDirectorySearch) {
            val activeDirConfig = requireNotNull(dirConfig)
            val url = resolveFeedUrl(normalized)
            val (doc, fromCache) = fetchDocument(url)
            val entries = activeDirConfig.parser(doc, descriptor)
            if (entries.isEmpty() && !looksEmpty(doc)) {
                RavenLog.w(LOG_TAG, "${descriptor.id.value} directory search returned no entries url=${LogRedactor.redactUrl(url)}")
                throw SiteException.ParseError(
                    message = "${descriptor.displayName} 目录搜索未返回可识别结果，请稍后重试",
                    siteId = siteId,
                )
            }
            val parsedTotal = activeDirConfig.directoryTotalPages?.invoke(doc) ?: parseTotalPages(doc)
            val totalPages = parsedTotal?.coerceAtLeast(page) ?: page
            val hasMore = page < totalPages
            return FeedPage(
                items = entries.map { entry ->
                    MediaItem(
                        siteId = siteId,
                        id = entry.id,
                        url = entry.url,
                        kind = descriptor.primaryKind,
                        title = entry.title,
                        coverUrl = entry.coverUrl,
                        pageCount = entry.itemCount,
                        extra = mapOf(
                            "isDirectoryEntry" to "true",
                            "directoryKind" to entry.kind.name,
                        ),
                    )
                },
                nextPage = if (hasMore) page + 1 else null,
                hasMore = hasMore,
                totalPages = totalPages,
                title = feedTitle(normalized),
                fromCache = fromCache,
            )
        }
        return loadFeed(normalized)
    }

    // ---- GallerySource ----

    override suspend fun loadGalleryDetail(url: String): GalleryDetail {
        val canonical = canonicalizePostUrl(url) ?: run {
            RavenLog.w(LOG_TAG, "${descriptor.id.value} unrecognized gallery URL=${LogRedactor.redactUrl(url)}")
            throw SiteException.ParseError("无法识别 ${descriptor.displayName} 图集地址", siteId)
        }
        val firstPageUrl = config.postUrlRule.contentPageUrlBuilder(canonical, 1)
        val (firstDoc, _) = fetchDocument(firstPageUrl)
        val firstExtracted = detailParser.extractImagesWithThumbs(firstDoc)
        val title = extractDetailTitle(firstDoc)
        val coverUrl = extractDetailCover(firstDoc, firstExtracted.images)
        val embeddedVideos = config.embeddedVideoExtractor
            ?.invoke(firstDoc, canonical, title, coverUrl)
            .orEmpty()

        if (firstExtracted.images.isEmpty() && embeddedVideos.isEmpty()) {
            RavenLog.w(LOG_TAG, "${descriptor.id.value} gallery contains no readable images url=${LogRedactor.redactUrl(canonical)}")
            throw SiteException.ParseError(
                message = "${descriptor.displayName} 未找到可浏览的图片内容",
                siteId = siteId,
            )
        }

        val contentPageCount = validatedContentPageCount(firstDoc, canonical)
        val pages: List<GalleryPage>
        if (firstExtracted.images.isNotEmpty()) {
            cacheContentPage(canonical, 1, firstExtracted.images, firstExtracted.thumbs)
            // Capacity is the *validated* count, never the raw site claim (bounded by MAX_CONTENT_PAGES).
            val imagesByPage = LinkedHashMap<Int, List<String>>(contentPageCount)
            val thumbsByPage = LinkedHashMap<Int, List<String?>>(contentPageCount)
            val sizes = ArrayList<Int>(contentPageCount)
            val fetchedExtras = if (contentPageCount > 1) {
                fetchContentPagesInBatches(canonical, contentPageCount)
            } else {
                emptyMap()
            }
            for (contentPage in 1..contentPageCount) {
                val extracted = if (contentPage == 1) {
                    firstExtracted
                } else {
                    fetchedExtras.getValue(contentPage)
                }
                if (extracted.images.isEmpty()) {
                    RavenLog.w(LOG_TAG, "${descriptor.id.value} content page $contentPage empty url=${LogRedactor.redactUrl(canonical)}")
                    throw SiteException.ParseError(
                        message = "${descriptor.displayName} 第 $contentPage 分页未找到图片",
                        siteId = siteId,
                    )
                }
                imagesByPage[contentPage] = extracted.images
                thumbsByPage[contentPage] = extracted.thumbs
                sizes += extracted.images.size
            }
            pages = PhotoPageAddress.buildPages(
                pageSizes = sizes,
                contentPageUrlFor = { page -> config.postUrlRule.contentPageUrlBuilder(canonical, page) },
                resolvedImagesByPage = imagesByPage,
                resolvedThumbsByPage = thumbsByPage,
            )
        } else {
            pages = emptyList()
        }

        val metadata = extractDetailMetadata(firstDoc)
        val dateLabel = extractDetailDate(firstDoc, canonical)
        val aspectRatio = extractDetailAspectRatio(firstDoc)
        val related = extractDetailRelated(firstDoc, canonical)
        val comments = extractDetailComments(firstDoc)
        val postId = extractPostId(canonical) ?: run {
            RavenLog.w(LOG_TAG, "${descriptor.id.value} unable to derive post ID url=${LogRedactor.redactUrl(canonical)}")
            throw SiteException.ParseError("无法解析 ${descriptor.displayName} 作品编号", siteId)
        }
        val totalImages = pages.size
        val item = MediaItem(
            siteId = siteId,
            id = postId,
            url = canonical,
            kind = descriptor.primaryKind,
            title = title,
            coverUrl = coverUrl,
            coverAspectRatio = aspectRatio,
            pageCount = totalImages,
            dateLabel = dateLabel.ifBlank { null },
            author = metadata.authors.firstOrNull(),
            tags = metadata.tags,
        )
        val description = config.metadataSpec.descriptionBuilder?.invoke(firstDoc, totalImages, contentPageCount)
            ?: detailParser.defaultDescription(totalImages, contentPageCount)

        return GalleryDetail(
            item = item,
            description = description,
            pageCount = totalImages,
            pages = pages,
            tags = metadata.tags,
            authors = metadata.authors,
            characters = metadata.characters,
            categories = metadata.categories,
            comments = comments,
            related = related,
            embeddedVideos = embeddedVideos,
            previewPageSize = firstExtracted.images.size.takeIf { it > 0 },
            fileSizeLabel = metadata.fileSizeLabel,
        )
    }

    override suspend fun loadGalleryPage(
        detail: GalleryDetail,
        pageIndex: Int,
        forceReload: Boolean,
    ): GalleryPage {
        if (pageIndex < 1) {
            throw SiteException.ParseError("图集页码无效：$pageIndex", siteId)
        }
        val existing = detail.pages.firstOrNull { it.index == pageIndex }
        if (existing != null) {
            if (!forceReload && existing.imageUrl.isNotBlank()) return existing
            return resolvePageImage(existing.pageUrl, preferOriginal = false, forceReload = forceReload)
        }

        // Sparse detail fallback: resolve deterministically by walking content pages.
        val canonical = canonicalizePostUrl(detail.item.url) ?: run {
            RavenLog.w(LOG_TAG, "${descriptor.id.value} unrecognized gallery URL=${LogRedactor.redactUrl(detail.item.url)}")
            throw SiteException.ParseError("无法识别 ${descriptor.displayName} 图集地址", siteId)
        }
        var remaining = pageIndex - 1
        var contentPage = 1
        repeat(MAX_SPARSE_WALK_PAGES) {
            val extracted = loadAndCacheContentPage(canonical, contentPage, forceReload = forceReload)
            if (extracted.images.isEmpty()) {
                throw SiteException.ParseError(
                    message = "${descriptor.displayName} 第 $contentPage 分页未找到图片",
                    siteId = siteId,
                )
            }
            if (remaining < extracted.images.size) {
                val basePageUrl = config.postUrlRule.contentPageUrlBuilder(canonical, contentPage)
                val encodedUrl = PhotoPageAddress.encode(basePageUrl, pageIndex, contentPage, remaining)
                val imageUrl = extracted.images[remaining]
                val thumb = extracted.thumbs.getOrNull(remaining)?.takeIf { it.isNotBlank() && it != imageUrl }
                return GalleryPage(
                    index = pageIndex,
                    pageUrl = encodedUrl,
                    imageUrl = imageUrl,
                    thumbUrl = thumb,
                )
            }
            remaining -= extracted.images.size
            contentPage++
        }
        RavenLog.w(LOG_TAG, "${descriptor.id.value} pageIndex=$pageIndex exceeded max walkable pages url=${LogRedactor.redactUrl(canonical)}")
        throw SiteException.ParseError(
            message = "页码超出图集可加载范围（第 $pageIndex 页）",
            siteId = siteId,
        )
    }

    override suspend fun resolvePageImage(
        pageUrl: String,
        preferOriginal: Boolean,
        forceReload: Boolean,
    ): GalleryPage {
        val identity = decodePageIdentity(pageUrl) ?: run {
            RavenLog.w(LOG_TAG, "${descriptor.id.value} unrecognized page URL=${LogRedactor.redactUrl(pageUrl)}")
            throw SiteException.ParseError("无法识别 ${descriptor.displayName} 图片页地址", siteId)
        }
        if (forceReload) {
            for (delta in 0 until PhotoPageAddress.MAX_DRIFT_PAGES) {
                evictContentPage(identity.canonicalUrl, identity.contentPage + delta)
            }
        }
        return PhotoPageAddress.resolveImage(
            identity = identity,
            rawPageUrl = pageUrl,
            siteId = siteId,
        ) { canonical, contentPage ->
            loadAndCacheContentPage(canonical, contentPage, forceReload = forceReload).images
        }
    }

    // ---- LinkResolver & Route Building ----

    override fun canHandle(url: String): Boolean = routes.canHandle(url)

    override fun canonicalize(url: String): String? = routes.canonicalize(url)

    override fun resolve(url: String): ResolvedLink? = routes.resolve(url)

    fun resolveFeedUrl(request: FeedRequest): String = routes.resolveFeedUrl(request)

    fun feedTitle(request: FeedRequest): String = routes.feedTitle(request)

    fun canonicalizePostUrl(rawUrl: String): String? = routes.canonicalizePostUrl(rawUrl)

    fun extractPostId(canonicalUrl: String): String? = routes.extractPostId(canonicalUrl)

    fun decodePageIdentity(rawUrl: String): PhotoPageIdentity? = routes.decodePageIdentity(rawUrl)

    // ---- Delegated Parsing Helpers (Public/Internal API Preserved) ----

    fun parseFeedDocument(doc: Document, request: FeedRequest, fromCache: Boolean = false): FeedPage =
        cardParser.parseFeedDocument(doc, request, fromCache)

    fun parseCards(doc: Document): List<MediaItem> = cardParser.parseCards(doc)

    fun parseTotalPages(doc: Document): Int? = cardParser.parseTotalPages(doc)

    fun looksEmpty(doc: Document): Boolean = cardParser.looksEmpty(doc)

    fun extractContentPageCount(doc: Document): Int = detailParser.extractContentPageCount(doc)

    fun extractImages(doc: Document): List<String> = detailParser.extractImages(doc)

    fun extractDetailTitle(doc: Document): String = detailParser.extractDetailTitle(doc)

    fun extractDetailCover(doc: Document, images: List<String>): String =
        detailParser.extractDetailCover(doc, images)

    fun extractDetailDate(doc: Document, canonicalUrl: String = doc.location()): String =
        detailParser.extractDetailDate(doc, canonicalUrl)

    fun extractDetailAspectRatio(doc: Document): Float? = detailParser.extractDetailAspectRatio(doc)

    fun extractDetailMetadata(doc: Document): ExtractedGalleryMetadata =
        detailParser.extractDetailMetadata(doc)

    fun extractDetailRelated(doc: Document, canonicalUrl: String): List<MediaItem> =
        detailParser.extractDetailRelated(doc, canonicalUrl)

    fun extractDetailComments(doc: Document): List<CommentItem> =
        detailParser.extractDetailComments(doc)

    /**
     * Clamps a site-claimed content-page count to [MAX_CONTENT_PAGES] so a hostile or corrupted
     * pagination node can never drive unbounded array allocation or coroutine fan-out.
     */
    fun validatedContentPageCount(doc: Document, canonical: String): Int {
        val claimed = extractContentPageCount(doc)
        if (claimed < 1) {
            RavenLog.w(LOG_TAG, "${descriptor.id.value} invalid content page count=$claimed url=${LogRedactor.redactUrl(canonical)}")
            throw SiteException.ParseError(
                message = "${descriptor.displayName} 返回的分页数量异常",
                siteId = siteId,
            )
        }
        return claimed.coerceAtMost(MAX_CONTENT_PAGES)
    }

    // ---- Internal HTTP & Cache Helpers ----

    internal suspend fun fetchDocument(
        url: String,
        headers: Map<String, String> = emptyMap(),
        allowCache: Boolean = true,
    ): Pair<Document, Boolean> {
        val response = httpClient.getText(
            url = url,
            siteId = siteId,
            kind = SiteRequestKind.PAGE,
            headers = headers,
            allowCache = allowCache,
        )
        val body = response.bodyText()
        val cfMitigated = response.header("cf-mitigated")
        val safeUrl = LogRedactor.redactUrl(url)
        when (response.code) {
            in 200..299 -> {
                if (GalleryUrlUtils.isChallengeHtml(body, cfMitigated)) {
                    RavenLog.w(LOG_TAG, "${descriptor.id.value} browser challenge on 2xx url=$safeUrl")
                    throw SiteException.Forbidden(
                        isChallenge = true,
                        message = "${descriptor.displayName} 触发了浏览器验证，请稍后重试或调整网络",
                        siteId = siteId,
                    )
                }
                val effectiveBase = response.finalUrl.ifBlank { url }
                return Jsoup.parse(body, effectiveBase) to response.fromCache
            }
            404 -> {
                RavenLog.w(LOG_TAG, "${descriptor.id.value} HTTP 404 url=$safeUrl")
                throw SiteException.NotFound("目标内容不存在 (HTTP 404)", siteId)
            }
            401 -> {
                RavenLog.w(LOG_TAG, "${descriptor.id.value} HTTP 401 url=$safeUrl")
                throw SiteException.AuthRequired("需要登录验证 (HTTP 401)", siteId)
            }
            403 -> {
                val challenged = GalleryUrlUtils.isChallengeHtml(body, cfMitigated)
                RavenLog.w(LOG_TAG, "${descriptor.id.value} HTTP 403 challenge=$challenged url=$safeUrl")
                throw SiteException.Forbidden(
                    isChallenge = challenged,
                    message = if (challenged) "${descriptor.displayName} 触发浏览器验证挑战 (HTTP 403)" else "访问被拒绝 (HTTP 403)",
                    siteId = siteId,
                )
            }
            429 -> {
                RavenLog.w(LOG_TAG, "${descriptor.id.value} HTTP 429 url=$safeUrl")
                throw SiteException.RateLimited(
                    retryAfterSeconds = response.retryAfterSeconds,
                    message = "请求过于频繁，请稍后重试 (HTTP 429)",
                    siteId = siteId,
                )
            }
            else -> {
                RavenLog.w(LOG_TAG, "${descriptor.id.value} HTTP ${response.code} url=$safeUrl")
                throw SiteException.Network("${descriptor.displayName} 请求失败 (HTTP ${response.code})", siteId)
            }
        }
    }

    private suspend fun fetchContentPagesInBatches(
        canonical: String,
        contentPageCount: Int,
    ): Map<Int, ExtractedImages> {
        val semaphore = Semaphore(CONTENT_PAGE_CONCURRENCY)
        val result = LinkedHashMap<Int, ExtractedImages>(contentPageCount)
        for (windowStart in 2..contentPageCount step CONTENT_PAGE_BATCH_SIZE) {
            val windowEnd = (windowStart + CONTENT_PAGE_BATCH_SIZE - 1).coerceAtMost(contentPageCount)
            val batch = coroutineScope {
                val deferreds = (windowStart..windowEnd).map { contentPage ->
                    async {
                        semaphore.withPermit {
                            contentPage to loadAndCacheContentPage(canonical, contentPage, forceReload = false)
                        }
                    }
                }
                deferreds.awaitAll()
            }
            batch.forEach { (contentPage, extracted) -> result[contentPage] = extracted }
        }
        return result
    }

    private suspend fun loadDirectoryEntries(
        dirConfig: DirectoryConfig,
        section: String,
        page: Int,
        query: String?,
    ): List<DirectoryEntry> {
        val url = dirConfig.urlBuilder(descriptor.baseUrl, section, page.coerceAtLeast(1), query)
            ?: return emptyList()
        val (doc, _) = fetchDocument(url)
        val entries = dirConfig.parser(doc, descriptor)
        if (entries.isEmpty() && !looksEmpty(doc)) {
            RavenLog.w(LOG_TAG, "${descriptor.id.value} directory empty section=$section url=${LogRedactor.redactUrl(url)}")
            throw SiteException.ParseError(
                message = "${descriptor.displayName} 目录未返回可识别条目",
                siteId = siteId,
            )
        }
        return entries
    }

    private suspend fun loadAndCacheContentPage(
        canonical: String,
        contentPage: Int,
        forceReload: Boolean,
    ): ExtractedImages {
        val key = cacheKey(canonical, contentPage)
        if (!forceReload) {
            val cachedImages = contentPageCache.get(key)
            if (cachedImages != null) {
                val cachedThumbs = contentThumbCache.get(key) ?: List(cachedImages.size) { null }
                return ExtractedImages(cachedImages, cachedThumbs)
            }
        }
        val pageUrl = config.postUrlRule.contentPageUrlBuilder(canonical, contentPage)
        val (doc, _) = fetchDocument(pageUrl, allowCache = !forceReload)
        val extracted = detailParser.extractImagesWithThumbs(doc)
        if (extracted.images.isNotEmpty()) {
            cacheContentPage(canonical, contentPage, extracted.images, extracted.thumbs)
        }
        return extracted
    }

    private fun cacheContentPage(
        canonical: String,
        contentPage: Int,
        images: List<String>,
        thumbs: List<String?>,
    ) {
        val key = cacheKey(canonical, contentPage)
        contentPageCache.put(key, images)
        contentThumbCache.put(key, thumbs)
    }

    private fun evictContentPage(canonical: String, contentPage: Int) {
        val key = cacheKey(canonical, contentPage)
        contentPageCache.remove(key)
        contentThumbCache.remove(key)
    }

    private fun cacheKey(canonical: String, contentPage: Int): String =
        "${siteId.value}|$canonical|$contentPage"

    companion object {
        private const val LOG_TAG = "PhotoEngine"
        private const val MAX_SPARSE_WALK_PAGES = 64

        /**
         * Hard ceiling on site-claimed content pagination. WordPress photo posts in practice stay
         * well under 30 pages; anything above this is a corrupted/hostile pager node.
         */
        internal const val MAX_CONTENT_PAGES = 32

        /** Coroutines per wave; keeps peak live page objects bounded while saturating the 3-slot semaphore. */
        private const val CONTENT_PAGE_BATCH_SIZE = 6

        /** Concurrent in-flight content-page requests (network politeness ceiling). */
        private const val CONTENT_PAGE_CONCURRENCY = 3

        private val POSITIVE_NUMERIC_REGEX = Regex("^[1-9]\\d*$")
    }
}
