package com.raven.app.sites.gallery

import com.raven.app.core.common.SearchQueryProfile
import com.raven.app.core.common.SearchScriptHint
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.DirectoryEntry
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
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
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.numberedFeedPage
import org.jsoup.nodes.Document

/**
 * Unified declarative scraping engine for all 5 photo/gallery archives (`4khd`, `everia`, `4kup`,
 * `galleryepic`, `cosplaytele`).
 *
 * Centralizes HTTP document fetching, Cloudflare challenge detection, feed/search routing,
 * lazy-load + `srcset` + `<a href>` image extraction, ad/icon filtering, WP/custom metadata,
 * related galleries & comments extraction, content-page LRU caching, and stateless
 * `#flatIndex-contentPage-offset` addressing with 4-page drift tolerance.
 *
 * Signed rules use the native selector interpreter for every listing and content page.
 * Built-in plugins use the template-specific helpers in the other WordPressPhotoEngine files.
 */
class WordPressPhotoEngine internal constructor(
    val config: PhotoSiteConfig,
    internal val httpClient: HttpClientAdapter,
    private val rustRule: PhotoRule?,
    cacheCapacity: Int = 32,
) : SitePlugin, FeedSource, GallerySource, SearchSource, LinkResolver {

    constructor(config: PhotoSiteConfig, httpClient: HttpClientAdapter, cacheCapacity: Int = 32) :
        this(config, httpClient, rustRule = null, cacheCapacity = cacheCapacity)

    override val feedSource: FeedSource get() = this
    override val gallerySource: GallerySource get() = this
    override val linkResolver: LinkResolver get() = this
    override val searchQueryProfile = SearchQueryProfile(enabled = true, scriptHint = SearchScriptHint.ENGLISH_DOMINANT, strictAllTermsAnd = true)
    override val searchSource: SearchSource? get() = takeIf { supportedScopes.isNotEmpty() }
    override val directorySource: DirectorySource? get() = optionalDirectorySource
    override val descriptor: SiteDescriptor get() = config.descriptor
    internal val routes = WordPressPhotoRoutes(config)
    internal val cardParser = WordPressPhotoCardParser(config, routes)
    internal val detailParser = WordPressPhotoDetailParser(config, routes)

    internal val indexes = AlbumIndexes(descriptor.id)
    /** Caches decoded image lists per `(canonicalUrl, contentPage)` to avoid redundant page fetches while reading. */
    internal val contentPageCache = LruCache<String, ExtractedImages>(maxEntries = cacheCapacity)

    val optionalDirectorySource: DirectorySource? = config.directoryConfig?.let { dirConfig ->
        object : DirectorySource {
            override suspend fun loadDirectory(
                section: String,
                page: Int,
                query: String?,
            ): List<DirectoryEntry> = this@WordPressPhotoEngine.loadDirectoryEntries(dirConfig, section, page, query)

            override fun directorySections(): List<SiteSectionSpec> = dirConfig.sections
        }
    }

    // ---- SearchSource capabilities ----

    override val supportedScopes: Set<SearchScope>
        get() = descriptor.searchScopes.toSet()

    override val isDirectorySearch: Boolean
        get() = config.directoryConfig?.isDirectorySearch == true

    /** GalleryEpic author names resolve through the cosers directory instead of keyword search. */
    override fun isDirectorySearch(scope: SearchScope): Boolean =
        isDirectorySearch && (
            scope == SearchScope.ALL ||
                (config.routeScheme is PhotoRouteScheme.GalleryEpicRoutes && scope == SearchScope.AUTHOR)
            )

    override fun supportedSearchSorts(scope: SearchScope): List<FeedSort> =
        supportedSorts(FeedRequest(siteId = descriptor.id, query = "search", scope = scope))

    // ---- FeedSource ----

    override fun supportedSorts(request: FeedRequest): List<FeedSort> =
        config.sortsForRequest?.invoke(request) ?: descriptor.feedSorts

    override suspend fun loadHome(language: ComicLanguage): HomeFeed = this.loadHomePage(language)

    private fun listing(url: String) = (resolve(url) as? ResolvedLink.Feed)?.request

    override suspend fun loadFeed(request: FeedRequest): FeedPage {
        val rule = rustRule ?: return loadFeedPage(request)
        val searching = !request.query.isNullOrBlank()
        if (searching && request.scope !in supportedScopes) throw SiteException.Unsupported("不支持此搜索范围", id)
        val normalized = request.copy(page = request.page.coerceAtLeast(1))
        val url = resolveFeedUrl(normalized)
        val source = try {
            fetchPage(url, timeoutMs = if (searching) 40_000L else null)
        } catch (error: SiteException.NotFound) {
            if (!searching) throw error
            return FeedPage(emptyList(), title = feedTitle(normalized))
        }
        val current = listing(source.location)
        if (searching && (current == null || current != listing(url))) {
            throw SiteException.ParseError("搜索结果跳转到了其他列表", id)
        }
        val spec = config.cardSpec
        val result = if (rule.jsonTitle != null) RustRuleEngine.jsonFeed(source, rule, id) else RustRuleEngine.extractFeed(
            source, spec.itemSelectors.first(), spec.linkSelectors.first().removeSuffix("[href]"),
            rule.thumb ?: "img", rule.pager ?: "a.page-numbers",
        )
        val items = result.cards.mapNotNull { card ->
            val canonical = canonicalizePostUrl(card.href) ?: return@mapNotNull null
            val postId = extractPostId(canonical) ?: return@mapNotNull null
            MediaItem(
                siteId = id, id = postId, url = canonical, kind = descriptor.primaryKind,
                title = card.title, coverUrl = card.cover.takeUnless(GalleryUrlUtils::isLikelyAdOrIconUrl).orEmpty(),
                coverAspectRatio = spec.defaultAspectRatio,
            )
        }.distinctBy { it.id }
        val last = result.pager.mapNotNull(::listing)
            .filter { current != null && it.copy(page = current.page) == current }
            .maxOfOrNull { it.page }
        return numberedFeedPage(items, normalized.page, last, feedTitle(normalized), source.fromCache)
    }

    override suspend fun search(request: FeedRequest): FeedPage = searchFeed(request)

    // ---- GallerySource ----

    private fun ruleAlbum(source: GalleryHttpPage, rule: PhotoRule): RustRuleEngine.Album {
        val spec = config.imageSpec as ImageExtractionSpec.DomImages
        // Built-in templates also use external CDNs checked by config.allowsMedia below.
        val allowedHost = if (id.isKnown) "" else rule.host
        val album = if (rule.jsonTitle != null) RustRuleEngine.jsonAlbum(source, rule, id) else RustRuleEngine.Album(
            null, RustRuleEngine.extractDetail(source, spec.containerSelectors.first(), rule.image ?: "img", allowedHost),
        )
        val filtered = album.images
            .filter { config.allowsMedia(it) && !GalleryUrlUtils.isLikelyAdOrIconUrl(it) }
            .ifEmpty { throw SiteException.ParseError("图集未找到可浏览的图片内容", id) }
        return album.copy(images = filtered)
    }

    override suspend fun loadGalleryDetail(url: String): GalleryDetail {
        val rule = rustRule ?: return loadDetail(url)
        val canonical = canonicalizePostUrl(url) ?: throw SiteException.ParseError("无法识别图集地址", id)
        val postId = extractPostId(canonical) ?: throw SiteException.ParseError("无法解析作品编号", id)
        val source = fetchPostPage(canonical, 1)
        val album = ruleAlbum(source, rule)
        val first = album.images
        // The native WordPress article projection supplies metadata and content pagination only.
        val article = if (rule.jsonTitle == null) rustArticle(source, canonical) else null
        val count = article?.pageCount ?: 1
        if (count !in 1..MAX_CONTENT_PAGES) throw SiteException.ParseError("图集分页超出加载范围", id)
        val blocks = mapOf(1 to first) + fetchAlbumPages(count) { ruleAlbum(fetchPostPage(canonical, it), rule).images }
        val pages = PhotoPageAddress.buildPages(
            (1..count).map { blocks.getValue(it).size },
            { config.postUrlRule.contentPageUrlBuilder(canonical, it) }, blocks,
        )
        val metadata = article?.metadata ?: ExtractedGalleryMetadata()
        val item = MediaItem(
            siteId = id, id = postId, url = canonical, kind = descriptor.primaryKind,
            title = album.title ?: article?.title ?: postId, coverUrl = first.first(), pageCount = pages.size,
            coverAspectRatio = article?.ratio, dateLabel = article?.date?.takeIf(String::isNotBlank),
            author = metadata.authors.firstOrNull(), tags = metadata.tags,
        )
        return GalleryDetail(
            item, detailParser.defaultDescription(pages.size, count), pages.size, pages,
            tags = metadata.tags, authors = metadata.authors, characters = metadata.characters,
            categories = metadata.categories, comments = article?.comments.orEmpty(), related = article?.related.orEmpty(),
            previewPageSize = first.size, fileSizeLabel = metadata.fileSizeLabel,
        )
    }

    override suspend fun loadGalleryPage(
        detail: GalleryDetail,
        pageIndex: Int,
        forceReload: Boolean,
    ): GalleryPage {
        if (rustRule == null) return loadGalleryPageImpl(detail, pageIndex, forceReload)
        val page = detail.pages.firstOrNull { it.index == pageIndex } ?: throw SiteException.ParseError("图集页码无效", id)
        return if (forceReload || page.imageUrl.isBlank()) resolvePageImage(page.pageUrl, false, forceReload) else page
    }

    override suspend fun resolvePageImage(
        pageUrl: String,
        preferOriginal: Boolean,
        forceReload: Boolean,
    ): GalleryPage {
        val rule = rustRule ?: return resolvePageImageImpl(pageUrl, preferOriginal, forceReload)
        val identity = decodePageIdentity(pageUrl) ?: throw SiteException.ParseError("无法识别图片页地址", id)
        return PhotoPageAddress.resolveImage(identity, pageUrl, id) { canonical, page ->
            ruleAlbum(fetchPostPage(canonical, page), rule).images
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

    /**
     * Rejects out-of-range site claims before building a gallery from incomplete pages.
     */
    fun validatedContentPageCount(doc: Document, canonical: String): Int =
        this.validateContentPageCount(doc, canonical)

    companion object {
        /**
         * Bounds the work needed to validate and load a full photo post.
         */
        internal const val MAX_CONTENT_PAGES = 32
    }
}
