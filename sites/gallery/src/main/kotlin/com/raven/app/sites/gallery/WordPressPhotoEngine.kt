package com.raven.app.sites.gallery

import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.common.SearchQueryProfile
import com.raven.app.core.common.SearchScriptHint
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
 * Feed, detail, page, and HTTP work lives in `WordPressPhotoEngine*` files; this class keeps the
 * public call surface and delegates to those helpers.
 */
class WordPressPhotoEngine(
    val config: PhotoSiteConfig,
    internal val httpClient: HttpClientAdapter,
    cacheCapacity: Int = 32,
) : SitePlugin, FeedSource, GallerySource, SearchSource, LinkResolver {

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

    override suspend fun loadFeed(request: FeedRequest): FeedPage = this.loadFeedPage(request)

    override suspend fun search(request: FeedRequest): FeedPage = this.searchFeed(request)

    // ---- GallerySource ----

    override suspend fun loadGalleryDetail(url: String): GalleryDetail = this.loadDetail(url)

    override suspend fun loadGalleryPage(
        detail: GalleryDetail,
        pageIndex: Int,
        forceReload: Boolean,
    ): GalleryPage = this.loadGalleryPageImpl(detail, pageIndex, forceReload)

    override suspend fun resolvePageImage(
        pageUrl: String,
        preferOriginal: Boolean,
        forceReload: Boolean,
    ): GalleryPage = this.resolvePageImageImpl(pageUrl, preferOriginal, forceReload)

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
