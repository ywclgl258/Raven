package com.raven.app.sites.gallery

import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSection
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.HomeFeed
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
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
import java.util.WeakHashMap
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

internal abstract class AlbumRoutes(descriptor: SiteDescriptor, private val imageSelector: String) :
    SitePageRoutes(descriptor) {
    abstract fun items(doc: Document): List<MediaItem>
    abstract fun metadata(doc: Document): ExtractedGalleryMetadata
    abstract fun isEmptySearch(doc: Document): Boolean
    fun related(doc: Document, item: MediaItem) =
        items(doc).distinctBy { it.browseKey }.filterNot { it.browseKey == item.browseKey }.take(24)
    open fun indexedPages(doc: Document, canonical: String, first: List<String>): List<GalleryPage>? = null
    abstract fun pageUrls(doc: Document, canonical: String): List<String>
    abstract fun isPageUrl(url: String, identity: PhotoPageIdentity): Boolean
    fun album(url: String) = resolve(url) as? ResolvedLink.Gallery

    fun image(img: Element?): String? {
        if (img == null || GalleryUrlUtils.isTinyIconElement(img)) return null
        val raw = GalleryUrlUtils.extractImgElementUrl(img, img.baseUri())
        return descriptor.publicMediaUrl(img.baseUri(), raw)?.takeUnless(GalleryUrlUtils::isLikelyAdOrIconUrl)
    }

    open fun images(doc: Document): List<String> =
        doc.select(imageSelector).mapNotNull(::image).distinct().ifEmpty {
            throw SiteException.ParseError("图集分页没有可浏览的图片", descriptor.id)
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
    override val feedSource: FeedSource = this
    override val searchSource: SearchSource = this
    override val supportedScopes = descriptor.searchScopes.toSet()

    override suspend fun search(request: FeedRequest): FeedPage {
        if (request.scope !in supportedScopes) throw SiteException.Unsupported("不支持此搜索范围", id)
        return if (request.query.isNullOrBlank()) FeedPage(emptyList()) else loadFeed(request)
    }

    override val gallerySource: GallerySource = this
    private val imageCache = LruCache<String, List<String>>(maxEntries = 32)
    private val pageLocks = LruCache<String, Mutex>(maxEntries = 32)
    // A live detail keeps its validated blocks even when other albums are opened.
    private val indexedAlbums = WeakHashMap<MediaItem, AlbumIndex>()

    @Synchronized
    private fun indexFor(detail: GalleryDetail): AlbumIndex? {
        val item = detail.item
        val size = item.extra["albumBlockSize"]?.toIntOrNull()?.takeIf { it in 1..detail.pages.size } ?: return null
        val initial = detail.pages.take(size).map { it.imageUrl }
        return indexedAlbums[item]?.takeIf { it.get(item.url) == initial } ?: AlbumIndex(detail.pages).also {
            it.put(item.url, initial)
            indexedAlbums[item] = it
        }
    }

    @Synchronized
    private fun activeIndex(canonical: String): AlbumIndex? =
        indexedAlbums.entries.firstOrNull { it.key.url == canonical }?.value

    // Sparse page addresses must keep their original offsets. Never cache a short or repeated block.
    private inner class AlbumIndex(pages: List<GalleryPage>) {
        private val sizes = pages.groupingBy { it.pageUrl.substringBefore('#') }.eachCount()
        private val loaded = mutableMapOf<String, List<String>>()

        @Synchronized
        fun get(url: String) = loaded[url]

        @Synchronized
        fun put(url: String, block: List<String>) {
            if (sizes[url] != block.size) throw SiteException.ParseError("图集未加载完整，请重试当前分段", id)
            val candidates = block.toSet()
            if (loaded.any { (other, images) -> other != url && images.any(candidates::contains) }) {
                throw SiteException.ParseError("图集分页返回了重复内容，请重试当前分段", id)
            }
            loaded[url] = block
        }
    }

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
        val (doc, cached) = fetchGalleryDocument(http, descriptor, url)
        val expected = linkResolver.resolve(url)
        if (expected !is ResolvedLink.Feed || linkResolver.resolve(doc.location()) != expected) {
            throw SiteException.ParseError("图集列表跳转到其他分区、查询或页码，请重试", id)
        }
        val items = linkResolver.items(doc).distinctBy { it.id }
        if (items.isEmpty() && (request.query.isNullOrBlank() || !linkResolver.isEmptySearch(doc))) {
            throw SiteException.ParseError("未找到作品列表", id)
        }
        val last = linkResolver.lastPage(doc.select("a[href]").eachAttr("abs:href"), request)
        return numberedFeedPage(items, request.page, last, request.query, cached)
    }

    private suspend fun document(url: String, canonical: String, reload: Boolean): Document {
        if (linkResolver.album(url)?.canonicalUrl != canonical) throw SiteException.Unsupported("图集分页地址无效", id)
        val (doc, _) = fetchGalleryDocument(http, descriptor, url, allowCache = !reload)
        if (linkResolver.album(doc.location())?.canonicalUrl != canonical ||
            (url != canonical && doc.location().substringBefore('#') == canonical)
        ) {
            throw SiteException.ParseError("图集分页跳转到其他作品", id)
        }
        return doc
    }

    private suspend fun images(
        url: String, canonical: String, reload: Boolean, index: AlbumIndex? = null,
    ): List<String> {
        fun cached() = if (index != null) index.get(url) else imageCache.get(url)
        if (!reload) cached()?.let { return it }
        val lock = synchronized(pageLocks) { pageLocks.getOrPut(url) { Mutex() } }
        return lock.withLock {
            if (!reload) cached()?.let { return@withLock it }
            val block = linkResolver.images(document(url, canonical, reload = true))
            currentCoroutineContext().ensureActive()
            index?.put(url, block) ?: imageCache.put(url, block)
            block
        }
    }

    override suspend fun loadGalleryDetail(url: String): GalleryDetail {
        val work = linkResolver.album(url) ?: throw SiteException.Unsupported("无效的图集链接", id)
        val canonical = work.canonicalUrl
        val first = document(canonical, canonical, reload = false)
        val title = first.selectFirst("h1, .page-header h2, .article-header h2")?.text().orEmpty().ifBlank { first.title() }
        if (title.isBlank()) throw SiteException.ParseError("未找到图集标题", id)
        val initial = linkResolver.images(first)
        val indexed = linkResolver.indexedPages(first, canonical, initial)
        val pages = indexed ?: enumeratePages(linkResolver.pageUrls(first, canonical), initial, title)
        val extra = if (indexed != null) mapOf("albumBlockSize" to initial.size.toString()) else emptyMap()
        val info = linkResolver.metadata(first)
        val item = MediaItem(
            id, work.id, canonical, MediaKind.PHOTO, title, initial.first(),
            pageCount = pages.size, extra = extra, tags = info.tags, author = info.authors.firstOrNull(),
        )
        val detail = GalleryDetail(
            item, pageCount = pages.size, pages = pages, previewPageSize = initial.size,
            tags = info.tags, authors = info.authors, related = linkResolver.related(first, item),
        )
        indexFor(detail)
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
        val index = if (detail != null) indexFor(detail) else activeIndex(identity.canonicalUrl)
        val image = images(url, identity.canonicalUrl, forceReload, index).getOrNull(identity.offset)
            ?: throw SiteException.ParseError("分页内容已变化，请刷新图集", id)
        return GalleryPage(identity.flatIndex, pageUrl, image)
    }
}
