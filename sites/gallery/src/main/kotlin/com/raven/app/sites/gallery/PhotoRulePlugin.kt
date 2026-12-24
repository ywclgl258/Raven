package com.raven.app.sites.gallery

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSection
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.HomeFeed
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.GallerySource
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.RequestSessionScope
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.numberedFeedPage
import java.net.URI

internal data class PhotoRule(
    val host: String,
    val name: String,
    val searchable: Boolean,
    val item: String?,
    val link: String?,
    val thumb: String?,
    val container: String?,
    val image: String?,
    val pager: String?,
)

private val templates = mapOf(
    SiteId.COSBLAY to ::buildCosblayConfig,
    SiteId.FOURKHD to ::buildFourKhdConfig,
    SiteId.FOURKUP to ::buildFourKupConfig,
)

internal object RustRuleEngine {
    data class Card(val href: String, val title: String, val cover: String)
    data class Listing(val cards: List<Card>, val pager: List<String>)

    fun validate(bytes: ByteArray): PhotoRule = requireNotNull(RustParsers.request(262, { bytes(bytes) }) {
        PhotoRule(
            host = text(),
            name = text(),
            searchable = flag(),
            item = text().ifEmpty { null },
            link = text().ifEmpty { null },
            thumb = text().ifEmpty { null },
            container = text().ifEmpty { null },
            image = text().ifEmpty { null },
            pager = text().ifEmpty { null },
        )
    })

    fun feed(page: GalleryHttpPage, item: String, link: String, thumb: String, pager: String): Listing =
        requireNotNull(RustParsers.request(264, {
            int(0)
            text(page.location)
            text(page.html)
            text(item)
            text(link)
            text(thumb)
            text(pager)
        }) {
            Listing(List(count(12)) { Card(text(), text(), text()) }, List(count(4)) { text() })
        })

    fun detail(page: GalleryHttpPage, container: String, image: String, allowedHost: String): List<String> =
        requireNotNull(RustParsers.request(264, {
            int(1)
            text(page.location)
            text(page.html)
            text(container)
            text(image)
            text(allowedHost)
        }) {
            List(count(4)) { text() }
        })
}

/** Built-in templates preserve their routes. New sites use numeric /<id>.html posts. */
fun photoRulePlugin(id: SiteId, bytes: ByteArray, http: HttpClientAdapter): SitePlugin {
    val rule = RustRuleEngine.validate(bytes)
    val (host, name, searchable) = rule
    val template = templates[id]?.invoke() ?: buildCosblayConfig()
    val original = template.descriptor
    val builtIn = id in templates
    require(!builtIn || !searchable)
    require(if (builtIn) host == original.defaultHost else !id.isKnown)
    val descriptor = if (builtIn) original else original.copy(
        id = id, displayName = name, shortName = name, defaultHost = host,
        sections = original.sections.take(1),
        searchScopes = if (searchable) listOf(SearchScope.ALL) else emptyList(),
        capabilities = if (searchable) original.capabilities + SiteCapability.SEARCH else original.capabilities - SiteCapability.SEARCH,
        networkProfile = original.networkProfile.copy(
            referer = "https://$host/", mediaReferer = "https://$host/", mediaDomains = setOf(host),
        ),
    )
    val cards = template.cardSpec
    val images = template.imageSpec as ImageExtractionSpec.DomImages
    val config = template.copy(
        descriptor = descriptor,
        restrictMediaHosts = true,
        routeScheme = if (builtIn) template.routeScheme else PhotoRouteScheme.WordPressPath(categoryQueryParam = null),
        cardSpec = cards.copy(
            itemSelectors = rule.item?.let(::listOf) ?: cards.itemSelectors,
            linkSelectors = rule.link?.let(::listOf) ?: cards.linkSelectors,
            thumbSelectors = rule.thumb?.let(::listOf) ?: cards.thumbSelectors,
            pagerLinkSelector = rule.pager ?: cards.pagerLinkSelector,
        ),
        imageSpec = images.copy(
            containerSelectors = rule.container?.let(::listOf) ?: images.containerSelectors,
            imageSelector = rule.image ?: if (builtIn) images.imageSelector else "img",
            allowedUrlSubstrings = if (builtIn) images.allowedUrlSubstrings else emptySet(),
        ),
    )
    val isolated = object : HttpClientAdapter {
        private fun owns(url: String) = URI.create(url).run { scheme == "https" && rawAuthority == descriptor.defaultHost }

        override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse {
            require(request.siteId == id && owns(request.url))
            val response = http.execute(
                request.copy(allowCookies = false, followRedirects = false, sessionScope = RequestSessionScope.ISOLATED),
            )
            require(response.finalUrl.isBlank() || owns(response.finalUrl))
            return response
        }
    }
    return RuleSite(WordPressPhotoEngine(config, isolated), rule, builtIn)
}

/** Keep template-specific sources for capabilities the signed patch leaves untouched. */
private class RuleSite(
    private val engine: WordPressPhotoEngine,
    private val rule: PhotoRule,
    builtIn: Boolean,
) : SitePlugin by engine, FeedSource, SearchSource by engine, GallerySource {
    private val customFeed = !builtIn || listOf(rule.item, rule.link, rule.thumb, rule.pager).any { it != null }
    override val feedSource: FeedSource = if (customFeed) this else engine
    override val searchSource: SearchSource? = if (customFeed) this.takeIf { engine.searchSource != null } else engine.searchSource
    override val gallerySource: GallerySource =
        if (!builtIn || rule.container != null || rule.image != null) this else engine

    override fun supportedSorts(request: FeedRequest) = engine.supportedSorts(request)

    override suspend fun loadHome(language: ComicLanguage): HomeFeed {
        val request = FeedRequest(id, section = "latest", language = language, sort = FeedSort.NEWEST)
        val page = loadFeed(request)
        return HomeFeed(
            id, page.items.take(5),
            listOf(FeedSection("latest", "最新写真", "刚发布的写真", page.items, request)),
            page, page.fromCache,
        )
    }

    override suspend fun search(request: FeedRequest): FeedPage {
        val query = request.query?.trim()
        if (query.isNullOrEmpty() && request.category.isNullOrBlank() && request.section.isNullOrBlank()) {
            return FeedPage(emptyList(), title = engine.feedTitle(request))
        }
        return loadFeed(request.copy(siteId = id, query = query))
    }

    private fun listing(url: String) = (engine.resolve(url) as? ResolvedLink.Feed)?.request

    override suspend fun loadFeed(request: FeedRequest): FeedPage {
        val searching = !request.query.isNullOrBlank()
        if (searching && request.scope !in supportedScopes) throw SiteException.Unsupported("不支持此搜索范围", id)
        val normalized = request.copy(page = request.page.coerceAtLeast(1))
        val url = engine.resolveFeedUrl(normalized)
        val source = try {
            engine.fetchPage(url, timeoutMs = if (searching) 40_000L else null)
        } catch (error: SiteException.NotFound) {
            if (!searching) throw error
            return FeedPage(emptyList(), title = engine.feedTitle(normalized))
        }
        val current = listing(source.location)
        if (searching && (current == null || current != listing(url))) {
            throw SiteException.ParseError("搜索结果跳转到了其他列表", id)
        }
        val spec = engine.config.cardSpec
        val result = RustRuleEngine.feed(
            source, spec.itemSelectors.first(), spec.linkSelectors.first().removeSuffix("[href]"),
            rule.thumb ?: "img", rule.pager ?: "a.page-numbers",
        )
        val items = result.cards.mapNotNull { card ->
            val canonical = engine.canonicalizePostUrl(card.href) ?: return@mapNotNull null
            val postId = engine.extractPostId(canonical) ?: return@mapNotNull null
            MediaItem(
                siteId = id, id = postId, url = canonical, kind = descriptor.primaryKind,
                title = card.title, coverUrl = card.cover.takeUnless(GalleryUrlUtils::isLikelyAdOrIconUrl).orEmpty(),
                coverAspectRatio = spec.defaultAspectRatio,
            )
        }.distinctBy { it.id }
        val last = result.pager.mapNotNull(::listing)
            .filter { current != null && it.copy(page = current.page) == current }
            .maxOfOrNull { it.page }
        return numberedFeedPage(items, normalized.page, last, engine.feedTitle(normalized), source.fromCache)
    }

    private fun images(source: GalleryHttpPage): List<String> {
        val spec = engine.config.imageSpec as ImageExtractionSpec.DomImages
        return RustRuleEngine.detail(source, spec.containerSelectors.first(), rule.image ?: "img", rule.host)
            .filter { engine.config.allowsMedia(it) && !GalleryUrlUtils.isLikelyAdOrIconUrl(it) }
            .ifEmpty { throw SiteException.ParseError("图集未找到可浏览的图片内容", id) }
    }

    override suspend fun loadGalleryDetail(url: String): GalleryDetail {
        val canonical = engine.canonicalizePostUrl(url) ?: throw SiteException.ParseError("无法识别图集地址", id)
        val postId = engine.extractPostId(canonical) ?: throw SiteException.ParseError("无法解析作品编号", id)
        val source = engine.fetchPostPage(canonical, 1)
        val first = images(source)
        // The native WordPress article projection supplies metadata and content pagination only.
        val article = engine.rustArticle(source, canonical)
        val count = article?.pageCount ?: 1
        if (count !in 1..WordPressPhotoEngine.MAX_CONTENT_PAGES) throw SiteException.ParseError("图集分页超出加载范围", id)
        val blocks = mapOf(1 to first) + fetchAlbumPages(count) { images(engine.fetchPostPage(canonical, it)) }
        val pages = PhotoPageAddress.buildPages(
            (1..count).map { blocks.getValue(it).size },
            { engine.config.postUrlRule.contentPageUrlBuilder(canonical, it) }, blocks,
        )
        val metadata = article?.metadata ?: ExtractedGalleryMetadata()
        val item = MediaItem(
            siteId = id, id = postId, url = canonical, kind = descriptor.primaryKind,
            title = article?.title ?: postId, coverUrl = first.first(), pageCount = pages.size,
            coverAspectRatio = article?.ratio, dateLabel = article?.date?.takeIf(String::isNotBlank),
            author = metadata.authors.firstOrNull(), tags = metadata.tags,
        )
        return GalleryDetail(
            item, engine.detailParser.defaultDescription(pages.size, count), pages.size, pages,
            tags = metadata.tags, authors = metadata.authors, characters = metadata.characters,
            categories = metadata.categories, comments = article?.comments.orEmpty(), related = article?.related.orEmpty(),
            previewPageSize = first.size, fileSizeLabel = metadata.fileSizeLabel,
        )
    }

    override suspend fun loadGalleryPage(detail: GalleryDetail, pageIndex: Int, forceReload: Boolean): GalleryPage {
        val page = detail.pages.firstOrNull { it.index == pageIndex } ?: throw SiteException.ParseError("图集页码无效", id)
        return if (forceReload || page.imageUrl.isBlank()) resolvePageImage(page.pageUrl, false, forceReload) else page
    }

    override suspend fun resolvePageImage(pageUrl: String, preferOriginal: Boolean, forceReload: Boolean): GalleryPage {
        val identity = engine.decodePageIdentity(pageUrl) ?: throw SiteException.ParseError("无法识别图片页地址", id)
        return PhotoPageAddress.resolveImage(identity, pageUrl, id) { canonical, page ->
            images(engine.fetchPostPage(canonical, page))
        }
    }
}
