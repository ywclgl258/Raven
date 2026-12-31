package com.raven.app.sites.gallery

import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.common.SearchQueryProfile
import com.raven.app.core.common.SearchScriptHint
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSection
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.HomeFeed
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.GallerySource
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.LruCache
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SitePageRoutes
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.numberedFeedPage
import com.raven.app.core.sitespi.publicMediaUrl
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

internal abstract class AlbumRoutes(descriptor: SiteDescriptor, val imageSelector: String) :
    SitePageRoutes(descriptor) {
    abstract fun items(doc: Document): List<MediaItem>
    abstract fun metadata(doc: Document): ExtractedGalleryMetadata
    abstract fun metadata(refs: List<Pair<String, String>>): ExtractedGalleryMetadata
    abstract fun isEmptySearch(doc: Document): Boolean
    fun related(doc: Document, item: MediaItem) =
        items(doc).distinctBy { it.browseKey }.filterNot { it.browseKey == item.browseKey }.take(24)
    open fun indexedPages(doc: AlbumDocument, canonical: String, first: List<String>): List<GalleryPage>? = null
    abstract fun pageUrls(doc: AlbumDocument, canonical: String): List<String>
    abstract fun isPageUrl(url: String, identity: PhotoPageIdentity): Boolean
    fun album(url: String) = resolve(url) as? ResolvedLink.Gallery

    fun image(img: Element?): String? {
        if (img == null || GalleryUrlUtils.isTinyIconElement(img)) return null
        val raw = GalleryUrlUtils.extractImgElementUrl(img, img.baseUri())
        return descriptor.publicMediaUrl(img.baseUri(), raw)?.takeUnless(GalleryUrlUtils::isLikelyAdOrIconUrl)
    }

    open fun validateHeading(heading: String, location: String) = Unit

    open val excludedImageContainers: List<String> = emptyList()

    private val imagesOnly get() = ImageExtractionSpec.DomImages(
        containerSelectors = emptyList(), imageSelector = imageSelector, excludedContainerSelectors = excludedImageContainers,
    )

    fun images(page: GalleryHttpPage): List<String> {
        val mode = if (descriptor.id == SiteId.BUONDUA) 3 else 2
        val parsed = page.rustImageNodes(imagesOnly, mode)
            ?: throw SiteException.ParseError("无法解析图集分页", descriptor.id)
        validateHeading(parsed.heading, page.location)
        return parsed.nodes.mapNotNull { node ->
            val raw = node.sources.firstOrNull { !GalleryUrlUtils.isLikelyAdOrIconUrl(it) }
            descriptor.publicMediaUrl(page.location, raw)?.takeUnless(GalleryUrlUtils::isLikelyAdOrIconUrl)
        }.distinct().ifEmpty {
            throw SiteException.ParseError("图集分页没有可浏览的图片", descriptor.id)
        }
    }

    fun images(doc: Document): List<String> {
        validateHeading(doc.selectFirst("h1")?.text().orEmpty(), doc.location())
        val excluded = excludedImageContainers.takeIf { it.isNotEmpty() }?.joinToString(", ")
        return doc.select(imageSelector)
            .filter { excluded == null || it.closest(excluded) == null }
            .mapNotNull(::image)
            .distinct()
            .ifEmpty {
                throw SiteException.ParseError("图集分页没有可浏览的图片", descriptor.id)
            }
    }

    fun checkedPages(count: Int, url: (Int) -> String): List<String> {
        if (count !in 1..WordPressPhotoEngine.MAX_CONTENT_PAGES) {
            throw SiteException.ParseError("图集分页超出可加载范围", descriptor.id)
        }
        return (1..count).map(url)
    }
}

internal open class PagedAlbumSite(
    private val http: HttpClientAdapter,
    final override val linkResolver: AlbumRoutes,
) : SitePlugin, FeedSource, GallerySource, SearchSource {
    override suspend fun workFeatures() = slideshowFeatures
    final override val descriptor = linkResolver.descriptor
    override val searchQueryProfile = SearchQueryProfile(enabled = true, scriptHint = SearchScriptHint.MIXED)
    override val feedSource: FeedSource = this
    override val searchSource: SearchSource = this
    override val supportedScopes = descriptor.searchScopes.toSet()

    override suspend fun search(request: FeedRequest): FeedPage {
        if (request.scope !in supportedScopes) throw SiteException.Unsupported("不支持此搜索范围", id)
        if (request.query.isNullOrBlank()) return FeedPage(emptyList())
        return try {
            loadFeed(request)
        } catch (error: SiteException.NotFound) {
            // A scoped archive slug that does not exist falls back to the site's keyword search;
            // a 404 on the keyword search itself simply means "no results".
            if (request.scope != SearchScope.ALL && SearchScope.ALL in supportedScopes) {
                loadFeed(request.copy(scope = SearchScope.ALL))
            } else {
                FeedPage(items = emptyList(), title = request.query)
            }
        }
    }

    override val gallerySource: GallerySource = this
    private val imageCache = LruCache<String, List<String>>(maxEntries = 32)
    private val pageLocks = LruCache<String, Mutex>(maxEntries = 32)
    private val indexes = AlbumIndexes(id)

    override suspend fun loadHome(language: ComicLanguage): HomeFeed {
        val section = descriptor.sections.first()
        val request = FeedRequest(id, section.id, language = language)
        val page = loadFeed(request)
        return HomeFeed(
            siteId = id, heroItems = page.items.take(5), primaryFeedPage = page, fromCache = page.fromCache,
            sections = listOf(FeedSection(section.id, section.title, items = page.items, seeAllRequest = request)),
        )
    }

    override suspend fun loadFeed(request: FeedRequest): FeedPage {
        val url = linkResolver.requireFeedUrl(request)
        val source = fetchGalleryPage(http, descriptor, url, parser = linkResolver.albumParser(detail = false))
        val expected = linkResolver.resolve(url)
        if (expected !is ResolvedLink.Feed || linkResolver.resolve(source.location) != expected) {
            throw SiteException.ParseError("图集列表跳转到其他分区、查询或页码，请重试", id)
        }
        val doc = linkResolver.albumDocument(source, detail = false)
        val items = doc.cards.distinctBy { it.id }
        if (items.isEmpty() && request.query.isNullOrBlank()) {
            throw SiteException.ParseError("未找到作品列表", id)
        }
        val last = linkResolver.lastPage(doc.links, request)
        return numberedFeedPage(items, request.page, last, request.query, source.fromCache)
    }

    private suspend fun albumPage(
        url: String, canonical: String, reload: Boolean, detail: Boolean = false,
    ): GalleryHttpPage {
        if (linkResolver.album(url)?.canonicalUrl != canonical) throw SiteException.Unsupported("图集分页地址无效", id)
        val source = fetchGalleryPage(
            http, descriptor, url, allowCache = !reload,
            parser = if (detail) linkResolver.albumParser(detail = true) else null,
        )
        if (linkResolver.album(source.location)?.canonicalUrl != canonical ||
            (url != canonical && source.location.substringBefore('#') == canonical)
        ) {
            throw SiteException.ParseError("图集分页跳转到其他作品", id)
        }
        return source
    }

    private suspend fun images(
        url: String, canonical: String, reload: Boolean, index: AlbumIndexes.AlbumIndex? = null,
    ): List<String> {
        suspend fun load() = linkResolver.images(albumPage(url, canonical, reload = reload))
        if (index != null) return index.images(url, reload) { load() }
        if (!reload) imageCache.get(url)?.let { return it }
        val lock = synchronized(pageLocks) { pageLocks.getOrPut(url) { Mutex() } }
        return lock.withLock {
            if (!reload) imageCache.get(url)?.let { return@withLock it }
            val block = load()
            currentCoroutineContext().ensureActive()
            imageCache.put(url, block)
            block
        }
    }

    override suspend fun loadGalleryDetail(url: String): GalleryDetail {
        val work = linkResolver.album(url) ?: throw SiteException.Unsupported("无效的图集链接", id)
        val canonical = work.canonicalUrl
        val source = albumPage(canonical, canonical, reload = false, detail = true)
        val first = linkResolver.albumDocument(source, detail = true)
        val title = first.title
        val initial = first.initial
        val indexed = linkResolver.indexedPages(first, canonical, initial)
        val pages = indexed ?: enumeratePages(linkResolver.pageUrls(first, canonical), initial, title)
        val extra = if (indexed != null) mapOf("albumBlockSize" to initial.size.toString()) else emptyMap()
        val info = first.metadata
        val item = MediaItem(
            id, work.id, canonical, MediaKind.PHOTO, title, initial.first(),
            pageCount = pages.size, extra = extra, tags = info.tags, author = info.authors.firstOrNull(),
        )
        val detail = GalleryDetail(
            item, pageCount = pages.size, pages = pages, previewPageSize = initial.size,
            tags = info.tags, authors = info.authors,
            related = first.cards.distinctBy { it.browseKey }.filterNot { it.browseKey == item.browseKey }.take(24),
        )
        indexes.indexFor(detail)
        return detail
    }

    private suspend fun enumeratePages(urls: List<String>, initial: List<String>, title: String): List<GalleryPage> {
        val canonical = urls.first()
        val extra = fetchAlbumPages(urls.size) { images(urls[it - 1], canonical, reload = false) }
        val blocks = mapOf(1 to initial) + extra
        val seen = HashSet<String>()
        blocks.forEach { (page, images) ->
            if (images.any { !seen.add(it) }) {
                imageCache.remove(urls[page - 1])
                throw SiteException.ParseError("图集分页返回了重复内容，请重试当前分段", id)
            }
        }
        val expected = if (id == SiteId.BUONDUA) WordPressPhotoCardParser.extractPhotoCountFromTitle(title) else null
        if (expected != null && expected != seen.size) {
            urls.forEach(imageCache::remove)
            throw SiteException.ParseError("图集未加载完整，原站标注 $expected 张，已取得 ${seen.size} 张，请重试", id)
        }
        imageCache.put(canonical, initial)
        return PhotoPageAddress.buildPages(blocks.values.map { it.size }, { urls[it - 1] }, blocks)
    }

    override suspend fun loadGalleryPage(detail: GalleryDetail, pageIndex: Int, forceReload: Boolean): GalleryPage {
        val page = detail.pages.firstOrNull { it.index == pageIndex }
            ?: throw SiteException.ParseError("图集页码无效", id)
        if (!forceReload && page.imageUrl.isNotBlank()) return page
        return resolveImage(page.pageUrl, forceReload, detail)
    }

    override suspend fun resolvePageImage(pageUrl: String, preferOriginal: Boolean, forceReload: Boolean): GalleryPage =
        resolveImage(pageUrl, forceReload, null)

    private suspend fun resolveImage(pageUrl: String, forceReload: Boolean, detail: GalleryDetail?): GalleryPage {
        val identity = PhotoPageAddress.decode(descriptor, pageUrl) { linkResolver.album(it)?.canonicalUrl }
            ?: throw SiteException.ParseError("图集页地址无效", id)
        val url = pageUrl.substringBefore('#')
        if (!linkResolver.isPageUrl(url, identity)) throw SiteException.ParseError("图集分页与页码不匹配", id)
        val index = if (detail != null) indexes.indexFor(detail) else indexes.activeIndex(identity.canonicalUrl)
        val image = images(url, identity.canonicalUrl, forceReload, index).getOrNull(identity.offset)
            ?: throw SiteException.ParseError("分页内容已变化，请刷新图集", id)
        return GalleryPage(identity.flatIndex, pageUrl, image)
    }
}
