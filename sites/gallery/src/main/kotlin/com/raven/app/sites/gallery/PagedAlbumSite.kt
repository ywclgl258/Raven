package com.raven.app.sites.gallery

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
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.GallerySource
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.LruCache
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SitePageRoutes
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.numberedFeedPage
import com.raven.app.core.sitespi.publicMediaUrl
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

internal abstract class AlbumRoutes(descriptor: SiteDescriptor, private val imageSelector: String) :
    SitePageRoutes(descriptor) {
    abstract fun items(doc: Document): List<MediaItem>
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
) : SitePlugin, FeedSource, GallerySource {
    final override val descriptor = linkResolver.descriptor
    override val feedSource: FeedSource = this
    override val gallerySource: GallerySource = this
    private val imageCache = LruCache<String, List<String>>(maxEntries = 32)
    private val pageLocks = LruCache<String, Mutex>(maxEntries = 32)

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
        if (linkResolver.resolve(doc.location()) !is ResolvedLink.Feed) {
            throw SiteException.ParseError("图集列表跳转到了未知页面", id)
        }
        val items = linkResolver.items(doc).distinctBy { it.id }
        if (items.isEmpty() && request.query.isNullOrBlank()) throw SiteException.ParseError("未找到作品列表", id)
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

    private suspend fun images(url: String, canonical: String, reload: Boolean): List<String> {
        if (!reload) imageCache.get(url)?.let { return it }
        val lock = synchronized(pageLocks) { pageLocks.getOrPut(url) { Mutex() } }
        return lock.withLock {
            if (!reload) imageCache.get(url)?.let { return@withLock it }
            linkResolver.images(document(url, canonical, reload)).also { imageCache.put(url, it) }
        }
    }

    override suspend fun loadGalleryDetail(url: String): GalleryDetail {
        val work = linkResolver.album(url) ?: throw SiteException.Unsupported("无效的图集链接", id)
        val canonical = work.canonicalUrl
        val first = document(canonical, canonical, reload = false)
        val title = first.selectFirst("h1, .page-header h2, .article-header h2")?.text().orEmpty().ifBlank { first.title() }
        if (title.isBlank()) throw SiteException.ParseError("未找到图集标题", id)
        val initial = linkResolver.images(first)
        imageCache.put(canonical, initial)
        val pages = linkResolver.indexedPages(first, canonical, initial)
            ?: enumeratePages(linkResolver.pageUrls(first, canonical), initial)
        val item = MediaItem(id, work.id, canonical, MediaKind.PHOTO, title, initial.first(), pageCount = pages.size)
        return GalleryDetail(item, pageCount = pages.size, pages = pages, previewPageSize = initial.size)
    }

    private suspend fun enumeratePages(urls: List<String>, initial: List<String>): List<GalleryPage> {
        val canonical = urls.first()
        val extra = fetchAlbumPages(urls.size) { images(urls[it - 1], canonical, reload = false) }
        val blocks = mapOf(1 to initial) + extra
        if (blocks.values.distinct().size != blocks.size) throw SiteException.ParseError("图集分页返回了重复内容", id)
        return PhotoPageAddress.buildPages(blocks.values.map { it.size }, { urls[it - 1] }, blocks)
    }

    override suspend fun loadGalleryPage(detail: GalleryDetail, pageIndex: Int, forceReload: Boolean): GalleryPage {
        val page = detail.pages.firstOrNull { it.index == pageIndex }
            ?: throw SiteException.ParseError("图集页码无效", id)
        if (!forceReload && page.imageUrl.isNotBlank()) return page
        return resolvePageImage(page.pageUrl, forceReload = forceReload)
    }

    override suspend fun resolvePageImage(pageUrl: String, preferOriginal: Boolean, forceReload: Boolean): GalleryPage {
        val identity = PhotoPageAddress.decode(descriptor, pageUrl) { linkResolver.album(it)?.canonicalUrl }
            ?: throw SiteException.ParseError("图集页地址无效", id)
        val url = pageUrl.substringBefore('#')
        if (!linkResolver.isPageUrl(url, identity)) throw SiteException.ParseError("图集分页与页码不匹配", id)
        val image = images(url, identity.canonicalUrl, forceReload).getOrNull(identity.offset)
            ?: throw SiteException.ParseError("分页内容已变化，请刷新图集", id)
        return GalleryPage(identity.flatIndex, pageUrl, image)
    }
}
