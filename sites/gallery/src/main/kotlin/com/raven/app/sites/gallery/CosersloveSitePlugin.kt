package com.raven.app.sites.gallery

import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.HomeFeed
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SearchScope
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.GallerySource
import com.raven.app.core.sitespi.GalleryUnlockCache
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.LruCache
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.SiteHttpMethod
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.VideoSource
import com.raven.app.core.sitespi.SiteRequestKind
import java.net.URI
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.jsoup.Jsoup

/**
 * CosersLove (https://coserslove.com) Astro photo archive.
 *
 * Album detail is paginated at /album/{uuid}/{page}; each page hides the remaining images behind a
 * "继续阅读" button. The challenge transport expands that content before capturing HTML, so one page
 * request returns every image of that page and the detail simply merges all pages.
 */
class CosersloveSitePlugin(
    private val httpClient: HttpClientAdapter,
) : SitePlugin, FeedSource, GallerySource, SearchSource, LinkResolver {

    private val videoSitemap = CosersloveVideoSitemap(httpClient)

    override val videoSource: VideoSource = cosersloveVideoSource(this, videoSitemap)

    override val descriptor: SiteDescriptor = buildCosersloveDescriptor()
    override val feedSource: FeedSource = this
    override val gallerySource: GallerySource = this
    override val searchSource: SearchSource = this
    override val linkResolver: LinkResolver = this

    /**
     * CosersLove image ids are UUID v5 and cannot be derived from the album, and every enumeration
     * sits behind a Cloudflare challenge, so a saved page table is never expired by us: whatever the
     * user has opened stays reopenable. Only an explicit refresh re-enumerates.
     */
    override val cachedDetailTtlMs: Long = Long.MAX_VALUE

    /** Read pages stay on disk; re-crawling this site needs another human challenge. */
    override val keepsReadingCacheForever: Boolean = true

    override suspend fun loadHome(language: ComicLanguage): HomeFeed {
        val request = FeedRequest(siteId = id, section = COSERSLOVE_LATEST_SECTION)
        return HomeFeed(siteId = id, primaryFeedPage = loadFeed(request), primaryFeedRequest = request)
    }

    override suspend fun loadFeed(request: FeedRequest): FeedPage {
        if (!request.query.isNullOrBlank() || !request.category.isNullOrBlank() || request.scope != SearchScope.ALL) {
            throw SiteException.Unsupported("CosersLove 仅支持最新图集与含视频频道", id)
        }
        val page = request.page.coerceAtLeast(1)
        val section = request.section?.trim().orEmpty().ifBlank { COSERSLOVE_LATEST_SECTION }
        if (section == COSERSLOVE_VIDEO_SECTION) return loadVideoFeed(page)
        val path = CosersloveParsers.feedPath(section, page)
            ?: throw SiteException.Unsupported("CosersLove 频道不可用", id)
        val doc = Jsoup.parse(fetchText(COSERSLOVE_BASE_URL + "/" + path), COSERSLOVE_BASE_URL)
        val items = CosersloveParsers.parseCards(doc)
        if (items.isEmpty() && page == 1) throw SiteException.ParseError("CosersLove 列表结构可能已更新", id)
        val hasMore = doc.selectFirst("a[rel=next], a[aria-label='Next page']") != null
        return FeedPage(
            items = items,
            nextPage = if (hasMore) page + 1 else null,
            hasMore = hasMore,
            title = "最新图集",
            fromCache = false,
        )
    }

    /**
     * The videos channel is driven by the challenge-free `videos.xml` sitemap, which holds the full
     * set (2,318 entries vs 1,018 reachable through the paged channel). Pages past the end return an
     * empty page instead of the channel's 404. If the 5.6 MB sitemap cannot be fetched, fall back to
     * the paged channel HTML, which the site caps at 43 pages.
     */
    private suspend fun loadVideoFeed(page: Int): FeedPage {
        val videos = try {
            videoSitemap.loadVideos()
        } catch (error: SiteException.Network) {
            RavenLog.w(TAG, "Videos sitemap unavailable (" + error.message + "), falling back to channel")
            return loadVideoFeedFromChannel(page)
        }
        val (items, hasMore) = videoSitemap.pageSlice(videos, page)
        return FeedPage(
            items = items,
            nextPage = if (hasMore) page + 1 else null,
            hasMore = hasMore,
            title = VIDEO_TITLE,
            fromCache = false,
        )
    }

    private suspend fun loadVideoFeedFromChannel(page: Int): FeedPage {
        val path = CosersloveParsers.feedPath(COSERSLOVE_VIDEO_SECTION, page)
            ?: throw SiteException.Unsupported("CosersLove 频道不可用", id)
        val doc = Jsoup.parse(fetchText(COSERSLOVE_BASE_URL + "/" + path), COSERSLOVE_BASE_URL)
        val items = CosersloveParsers.parseCards(doc)
        val hasMore = doc.selectFirst("a[rel=next], a[aria-label='Next page']") != null
        return FeedPage(
            items = items,
            nextPage = if (hasMore) page + 1 else null,
            hasMore = hasMore,
            title = VIDEO_TITLE,
            fromCache = false,
        )
    }

    /** The site's own `/api/search.json` endpoint answers without a challenge for plain HTTPS. */
    override suspend fun search(request: FeedRequest): FeedPage {
        val query = request.query?.trim().orEmpty()
        if (query.isEmpty()) return FeedPage(items = emptyList(), title = SEARCH_TITLE)
        if (request.scope != SearchScope.ALL) {
            throw SiteException.Unsupported("CosersLove 仅支持关键词搜索", id)
        }
        val page = request.page.coerceAtLeast(1)
        val keyword = HtmlUrlCleaner.encodeQueryParam(query)
        val suffix = if (page > 1) "&page=$page" else ""
        val body = withRetry { fetchText("$COSERSLOVE_BASE_URL/api/search.json?q=$keyword$suffix", SiteRequestKind.API) }
        val results = CosersloveParsers.parseSearchResults(body)
        val total = maxOf(page, results.totalPages ?: page)
        return FeedPage(
            items = results.items,
            nextPage = if (page < total) page + 1 else null,
            hasMore = page < total,
            totalPages = results.totalPages,
            title = "$SEARCH_TITLE：$query",
        )
    }

    override suspend fun loadGalleryDetail(url: String): GalleryDetail {
        val albumId = CosersloveParsers.albumId(url) ?: resolveVideoAlbum(url)
            ?: throw SiteException.ParseError("无法识别 CosersLove 图集地址", id)
        val canonical = CosersloveParsers.canonicalAlbumUrl(albumId)
        unlockedDetail(albumId, canonical)?.let { return it }
        val firstHtml = withRetry { fetchText(canonical) }
        val firstDoc = Jsoup.parse(firstHtml, COSERSLOVE_BASE_URL)
        val meta = CosersloveParsers.parseAlbum(firstDoc, albumId)
        val imageIds = collectImageIds(albumId, firstHtml, CosersloveParsers.localeOf(firstDoc), meta.lastPage)
        if (imageIds.isEmpty()) throw SiteException.ParseError("未在 CosersLove 图集中找到图片", id)
        albumImageCache.put(albumId, imageIds)
        val pages = DirectImageGallery.pages(
            canonical,
            images = imageIds.map { CosersloveParsers.imageUrl(albumId, it, "lg") },
            thumbs = imageIds.map { CosersloveParsers.imageUrl(albumId, it, "md") },
            originals = imageIds.map { CosersloveParsers.imageUrl(albumId, it, "xl") },
        )
        val images = pages.map { it.imageUrl }
        val item = MediaItem(
            siteId = id,
            id = albumId,
            url = canonical,
            kind = MediaKind.PHOTO,
            title = meta.title,
            coverUrl = meta.coverUrl.ifBlank { images.first() },
            pageCount = images.size,
            author = meta.author,
            tags = meta.tags,
        )
        return GalleryDetail(
            item = item,
            description = meta.description,
            pageCount = images.size,
            pages = pages,
            tags = meta.tags,
            authors = listOfNotNull(meta.author),
        )
    }

    /**
     * Builds the detail from a completed visible unlock instead of re-fetching a challenge-gated
     * album. Image ids are recovered from the collected URLs so every md/lg/xl tier stays consistent.
     */
    private fun unlockedDetail(albumId: String, canonical: String): GalleryDetail? {
        val unlocked = GalleryUnlockCache.peek(id, albumId) ?: return null
        val imageIds = unlocked.imageUrls
            .mapNotNull { CosersloveParsers.parseImageUrl(it)?.second }
            .filter { it.isNotBlank() }
            .distinct()
        // Keep the pending unlock when nothing parsed so a later attempt can still consume it.
        if (imageIds.isEmpty()) return null
        GalleryUnlockCache.take(id, albumId)
        albumImageCache.put(albumId, imageIds)
        val pages = DirectImageGallery.pages(
            canonical,
            images = imageIds.map { CosersloveParsers.imageUrl(albumId, it, "lg") },
            thumbs = imageIds.map { CosersloveParsers.imageUrl(albumId, it, "md") },
            originals = imageIds.map { CosersloveParsers.imageUrl(albumId, it, "xl") },
        )
        val images = pages.map { it.imageUrl }
        val item = MediaItem(
            siteId = id,
            id = albumId,
            url = canonical,
            kind = MediaKind.PHOTO,
            title = unlocked.title.ifBlank { albumId },
            coverUrl = images.firstOrNull().orEmpty(),
            pageCount = images.size,
        )
        return GalleryDetail(
            item = item,
            pageCount = images.size,
            pages = pages,
        )
    }

    override suspend fun loadGalleryPage(
        detail: GalleryDetail,
        pageIndex: Int,
        forceReload: Boolean,
    ): GalleryPage {
        if (pageIndex < 1) throw SiteException.ParseError("图集页码无效：" + pageIndex, id)
        detail.pages.firstOrNull { it.index == pageIndex }?.let { return it }
        return resolvePageImage(DirectImageGallery.pageUrl(detail.item.url, pageIndex), forceReload = forceReload)
    }

    override suspend fun resolvePageImage(
        pageUrl: String,
        preferOriginal: Boolean,
        forceReload: Boolean,
    ): GalleryPage {
        CosersloveParsers.parseImageUrl(pageUrl)?.let { (albumId, imageId) ->
            return imagePage(1, pageUrl, albumId, imageId, preferOriginal)
        }
        val (canonical, pageIndex) = DirectImageGallery.decodePageUrl(pageUrl)
            ?: throw SiteException.ParseError("无法识别 CosersLove 图片页地址", id)
        val albumId = CosersloveParsers.albumId(canonical)
            ?: throw SiteException.ParseError("无法识别 CosersLove 图集地址", id)
        val cached = if (forceReload) null else albumImageCache.get(albumId)
        val imageIds = cached ?: loadGalleryDetail(canonical).let { albumImageCache.get(albumId) }.orEmpty()
        val imageId = imageIds.getOrNull(pageIndex - 1)
            ?: throw SiteException.ParseError("页码超出图集可加载范围（第 " + pageIndex + " 页）", id)
        return imagePage(pageIndex, DirectImageGallery.pageUrl(canonical, pageIndex), albumId, imageId, preferOriginal)
    }

    private fun imagePage(index: Int, pageUrl: String, albumId: String, imageId: String, preferOriginal: Boolean): GalleryPage {
        val original = CosersloveParsers.imageUrl(albumId, imageId, "xl")
        return GalleryPage(
            index = index,
            pageUrl = pageUrl,
            imageUrl = if (preferOriginal) original else CosersloveParsers.imageUrl(albumId, imageId, "lg"),
            originalImageUrl = original,
            thumbUrl = CosersloveParsers.imageUrl(albumId, imageId, "md"),
        )
    }

    /** Merges, in reading order: page 1 inline + continue, then every later page inline + continue. */
    private suspend fun collectImageIds(albumId: String, firstHtml: String, locale: String, lastPage: Int): List<String> =
        coroutineScope {
            val permits = Semaphore(PAGE_CONCURRENCY)
            val firstExtra = async { permits.withPermit { fetchContinueIds(albumId, 1, locale) } }
            val later = (2..lastPage.coerceAtLeast(1)).map { page ->
                async {
                    permits.withPermit {
                        val html = withRetry { fetchText(CosersloveParsers.albumPageUrl(albumId, page)) }
                        CosersloveParsers.extractImageIds(html, albumId) + fetchContinueIds(albumId, page, locale)
                    }
                }
            }
            val ordered = LinkedHashSet<String>()
            ordered += CosersloveParsers.extractImageIds(firstHtml, albumId)
            ordered += firstExtra.await()
            later.forEach { ordered += it.await() }
            ordered.toList()
        }

    private suspend fun fetchContinueIds(albumId: String, page: Int, locale: String): List<String> {
        val response = withRetry {
            httpClient.execute(
                SiteHttpRequest(
                    url = COSERSLOVE_BASE_URL + "/api/reading/continue",
                    siteId = id,
                    method = SiteHttpMethod.POST,
                    kind = SiteRequestKind.API,
                    headers = mapOf("Accept" to "application/json"),
                    body = CosersloveParsers.continueRequestBody(albumId, page, locale).toByteArray(Charsets.UTF_8),
                    contentType = "application/json",
                ),
            ).also { if (!it.isSuccessful && it.code != 404) throw httpFailure(it) }
        }
        if (!response.isSuccessful) return emptyList()
        return CosersloveParsers.extractContinueImageIds(response.bodyText(), albumId)
    }

    private suspend fun <T> withRetry(block: suspend () -> T): T = try {
        block()
    } catch (_: SiteException.Network) {
        delay(RETRY_DELAY_MS)
        block()
    }

    override fun resolve(url: String): ResolvedLink? {
        val uri = runCatching { URI(url) }.getOrNull() ?: return null
        if (!uri.scheme.equals("https", ignoreCase = true)) return null
        if (!descriptor.matchesHost(uri.host.orEmpty())) return null
        CosersloveParsers.albumId(url)?.let { albumId ->
            return ResolvedLink.Gallery(id, albumId, CosersloveParsers.canonicalAlbumUrl(albumId))
        }
        CosersloveParsers.videoId(url)?.let { videoId ->
            return ResolvedLink.Video(id, videoId, COSERSLOVE_BASE_URL + "/video/" + videoId)
        }
        val (section, page) = CosersloveParsers.feedSectionAndPage(uri.path.orEmpty()) ?: return null
        return ResolvedLink.Feed(FeedRequest(siteId = id, section = section, page = page))
    }

    override fun canHandle(url: String): Boolean = resolve(url) != null

    override fun canonicalize(url: String): String? = when (val link = resolve(url)) {
        is ResolvedLink.Gallery -> link.canonicalUrl
        is ResolvedLink.Feed -> {
            val path = CosersloveParsers.feedPath(link.request.section, link.request.page).orEmpty()
            if (path.isBlank()) COSERSLOVE_BASE_URL + "/" else COSERSLOVE_BASE_URL + "/" + path
        }
        else -> null
    }

    private suspend fun resolveVideoAlbum(url: String): String? {
        val videoId = CosersloveParsers.videoId(url) ?: return null
        val doc = Jsoup.parse(fetchText(COSERSLOVE_BASE_URL + "/video/" + videoId), COSERSLOVE_BASE_URL)
        return CosersloveParsers.albumLink(doc)
    }

    private suspend fun fetchText(url: String, kind: SiteRequestKind = SiteRequestKind.PAGE): String {
        val response = httpClient.execute(
            SiteHttpRequest(url = url, siteId = id, kind = kind),
        )
        if (response.isSuccessful) return response.bodyText()
        throw httpFailure(response)
    }

    private fun httpFailure(response: SiteHttpResponse): SiteException {
        val challenge = response.header("cf-mitigated")?.equals("challenge", ignoreCase = true) == true ||
            response.bodyText().contains("Just a moment", ignoreCase = true)
        return when (response.code) {
            403 -> SiteException.Forbidden(isChallenge = challenge, message = "CosersLove 触发安全验证", siteId = id)
            404 -> SiteException.NotFound("CosersLove 资源不存在或已删除", id)
            else -> SiteException.Network("CosersLove 请求失败（HTTP " + response.code + "）", id)
        }
    }

    private val albumImageCache = LruCache<String, List<String>>(CACHE_ENTRIES)

    private companion object {
        const val TAG = "CosersloveSite"
        const val VIDEO_TITLE = "含视频"
        const val PAGE_CONCURRENCY = 3
        const val SEARCH_TITLE = "搜索"
        const val RETRY_DELAY_MS = 250L
        const val CACHE_ENTRIES = 32
    }
}
