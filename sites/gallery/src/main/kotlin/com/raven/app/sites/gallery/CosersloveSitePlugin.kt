package com.raven.app.sites.gallery

import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.common.SearchQueryProfile
import com.raven.app.core.common.SearchScriptHint
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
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
import com.raven.app.core.sitespi.GalleryImageCounts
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
import com.raven.app.core.sitespi.SiteRequestKind
import com.raven.app.core.sitespi.VideoSource
import com.raven.app.core.sitespi.isChallengeHtml as isSharedChallengeHtml
import com.raven.app.core.sitespi.throwIfNotSuccessful
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay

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

    override val videoSource: VideoSource = cosersloveVideoSource(videoSitemap)

    override val descriptor: SiteDescriptor = buildCosersloveDescriptor()
    override val searchQueryProfile = SearchQueryProfile(enabled = true, scriptHint = SearchScriptHint.MIXED)
    override val supportedScopes: Set<SearchScope> = descriptor.searchScopes.toSet()
    override val feedSource: FeedSource = this
    override suspend fun workFeatures() = mixedAlbumFeatures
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
        val section = request.section?.trim().orEmpty().ifBlank { COSERSLOVE_LATEST_SECTION }
        val page = request.page.coerceAtLeast(1)
        if (section == COSERSLOVE_COSER_SECTION) {
            val coserId = request.category?.trim()?.takeIf(CosersloveParsers::isUuid)
                ?: throw SiteException.Unsupported("CosersLove 模特频道不可用", id)
            return loadCoserFeed(coserId, page)
        }
        val matchingCategory = section == COSERSLOVE_VIDEO_SECTION && request.category == section
        if (!request.query.isNullOrBlank() || (!request.category.isNullOrBlank() && !matchingCategory) || request.scope != SearchScope.ALL) {
            throw SiteException.Unsupported("CosersLove 仅支持最新图集与视频频道", id)
        }
        if (section == COSERSLOVE_VIDEO_SECTION && request.cursor != ALBUM_CURSOR) {
            try {
                val (items, more) = videoSitemap.pageSlice(videoSitemap.loadVideos(), page)
                return FeedPage(
                    items = items,
                    nextPage = if (more) page + 1 else null,
                    nextCursor = VIDEO_CURSOR.takeIf { more },
                    hasMore = more,
                    title = "视频",
                )
            } catch (error: SiteException.Network) {
                if (request.cursor == VIDEO_CURSOR) throw error
                RavenLog.w(TAG, "Videos sitemap unavailable; using album channel")
            }
        }
        val path = CosersloveParsers.feedPath(section, page) ?: throw SiteException.Unsupported("CosersLove 频道不可用", id)
        val (items, hasMore) = CosersloveParsers.parseCards(fetchText("$COSERSLOVE_BASE_URL/$path"))
        val fallback = section == COSERSLOVE_VIDEO_SECTION
        if (items.isEmpty() && (page == 1 || fallback)) throw SiteException.ParseError("CosersLove 列表结构可能已更新", id)
        return FeedPage(
            items = if (fallback) items.map { it.copy(extra = it.extra + ("badge" to GALLERY_VIDEO_BADGE)) } else items,
            nextPage = if (hasMore) page + 1 else null,
            nextCursor = ALBUM_CURSOR.takeIf { fallback && hasMore },
            hasMore = hasMore,
            title = if (fallback) "含视频图集" else "最新图集",
        )
    }

    /** The site's own `/api/search.json` endpoint answers without a challenge for plain HTTPS. */
    override suspend fun search(request: FeedRequest): FeedPage {
        val query = request.query?.trim().orEmpty()
        if (query.isEmpty()) return FeedPage(items = emptyList(), title = SEARCH_TITLE)
        val page = request.page.coerceAtLeast(1)
        // A clicked author carries the coser UUID, which keyword search cannot answer (0 results).
        // Open the coser's own album feed instead; anything else searches by the readable name.
        if (request.scope == SearchScope.AUTHOR && CosersloveParsers.isUuid(query)) {
            return loadCoserFeed(query, page)
        }
        if (request.scope !in setOf(SearchScope.ALL, SearchScope.AUTHOR)) {
            throw SiteException.Unsupported("CosersLove 仅支持关键词搜索", id)
        }
        val keyword = HtmlUrlCleaner.encodeQueryParam(query)
        val suffix = if (page > 1) "&page=$page" else ""
        val body = withRetry { fetchText("$COSERSLOVE_BASE_URL/api/search.json?q=$keyword$suffix", SiteRequestKind.API) }
        val results = CosersloveParsers.parseSearchResults(body)
        imageCounts.remember(results.items)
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
        val unlocked = GalleryUnlockCache.take(id, albumId)
        if (unlocked != null) {
            val imageIds = unlocked.imageUrls.map { url ->
                CosersloveParsers.parseImageUrl(url)?.takeIf { it.first == albumId }?.second
                    ?: throw SiteException.ParseError("CosersLove 验证结果含无效图片，请重新验证", id)
            }.distinct()
            return detail(albumId, imageIds, unlocked.title.ifBlank { albumId })
        }
        val firstHtml = withRetry { fetchText(canonical) }
        val meta = CosersloveParsers.parseAlbum(firstHtml, albumId)
        val imageIds = collectImageIds(albumId, firstHtml, meta.locale, meta.lastPage)
        return detail(albumId, imageIds, meta.title, meta)
    }

    private suspend fun detail(albumId: String, imageIds: List<String>, title: String, meta: CosersloveAlbumMeta? = null): GalleryDetail {
        val canonical = CosersloveParsers.canonicalAlbumUrl(albumId)
        val pages = DirectImageGallery.pages(
            canonical,
            images = imageIds.map { CosersloveParsers.imageUrl(albumId, it, "lg") },
            thumbs = imageIds.map { CosersloveParsers.imageUrl(albumId, it, "md") },
            originals = imageIds.map { CosersloveParsers.imageUrl(albumId, it, "xl") },
        )
        val item = MediaItem(
            siteId = id,
            id = albumId,
            url = canonical,
            kind = MediaKind.PHOTO,
            title = title,
            coverUrl = meta?.coverUrl.orEmpty().ifBlank { pages.first().imageUrl },
            pageCount = pages.size,
            author = meta?.author,
            tags = meta?.tags.orEmpty(),
        )
        val detail = GalleryDetail(
            item = item,
            description = meta?.description.orEmpty(),
            pageCount = pages.size,
            pages = pages,
            tags = item.tags,
            authors = listOfNotNull(item.author),
            related = meta?.related.orEmpty(),
        )
        imageCounts.check(albumId, detail)
        albumImageCache.put(albumId, imageIds)
        return detail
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
            val ordered = linkedSetOf<String>()
            for (batch in (1..lastPage).asSequence().chunked(PAGE_CONCURRENCY)) {
                val pending = batch.associateWith { page -> async { readPage(albumId, page, locale, firstHtml) } }
                for ((page, images) in pending) {
                    if (!ordered.addAll(images.await())) throw missingPage(page)
                }
            }
            ordered.toList()
        }

    private suspend fun readPage(albumId: String, page: Int, locale: String, firstHtml: String): List<String> {
        val html = try {
            if (page == 1) firstHtml else withRetry { fetchText(CosersloveParsers.albumPageUrl(albumId, page)) }
        } catch (error: SiteException.NotFound) {
            throw missingPage(page, error)
        }
        val inline = CosersloveParsers.extractImageIds(html, albumId)
        if (inline.isEmpty()) throw missingPage(page)
        val extra = try {
            fetchContinueIds(albumId, page, locale)
        } catch (error: SiteException.ParseError) {
            throw missingPage(page, error)
        }
        if ("data-reading-button" in html && extra.none { it !in inline }) throw missingPage(page)
        return inline + extra
    }

    private fun missingPage(page: Int, cause: Throwable? = null) =
        SiteException.ParseError("CosersLove 图集第 $page 页缺失或重复，请重新加载", id, cause)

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
            ).cosersloveText(optional = true)
        }
        return CosersloveParsers.extractContinueImageIds(response, albumId)
    }

    private suspend fun <T> withRetry(block: suspend () -> T): T = try {
        block()
    } catch (_: SiteException.Network) {
        delay(RETRY_DELAY_MS)
        block()
    }

    override fun resolve(url: String): ResolvedLink? {
        val path = CosersloveParsers.pathOf(url) ?: return null
        CosersloveParsers.coserId(url)?.let { coserId ->
            return ResolvedLink.Feed(
                FeedRequest(
                    siteId = id,
                    section = COSERSLOVE_COSER_SECTION,
                    category = coserId,
                    page = CosersloveParsers.coserPage(url),
                ),
            )
        }
        CosersloveParsers.albumId(url)?.let { albumId ->
            return ResolvedLink.Gallery(id, albumId, CosersloveParsers.canonicalAlbumUrl(albumId))
        }
        CosersloveParsers.videoId(url)?.let { videoId ->
            return ResolvedLink.Video(id, videoId, CosersloveParsers.canonicalVideoUrl(videoId))
        }
        val (section, page) = CosersloveParsers.feedSectionAndPage(path) ?: return null
        return ResolvedLink.Feed(FeedRequest(siteId = id, section = section, page = page))
    }

    override fun canHandle(url: String): Boolean = resolve(url) != null

    override fun canonicalize(url: String): String? = when (val link = resolve(url)) {
        is ResolvedLink.Gallery -> link.canonicalUrl
        is ResolvedLink.Video -> link.canonicalUrl
        is ResolvedLink.Feed -> if (link.request.section == COSERSLOVE_COSER_SECTION) {
            link.request.category?.let { CosersloveParsers.coserFeedUrl(it, link.request.page) }
        } else {
            val path = CosersloveParsers.feedPath(link.request.section, link.request.page).orEmpty()
            if (path.isBlank()) COSERSLOVE_BASE_URL + "/" else COSERSLOVE_BASE_URL + "/" + path
        }
        else -> null
    }

    /** Coser pages reuse the same masonry album grid as the home feed. */
    private suspend fun loadCoserFeed(coserId: String, page: Int): FeedPage {
        val html = fetchText(CosersloveParsers.coserFeedUrl(coserId, page))
        val (items, hasMore, title) = CosersloveParsers.parseCards(html)
        return FeedPage(
            items = items,
            nextPage = if (hasMore) page + 1 else null,
            hasMore = hasMore,
            title = title.ifBlank { "Coser" },
        )
    }

    private suspend fun resolveVideoAlbum(url: String): String? {
        val videoId = CosersloveParsers.videoId(url) ?: return null
        return CosersloveParsers.albumLink(fetchText("$COSERSLOVE_BASE_URL/video/$videoId"))
    }

    private suspend fun fetchText(url: String, kind: SiteRequestKind = SiteRequestKind.PAGE): String {
        val response = httpClient.execute(
            SiteHttpRequest(url = url, siteId = id, kind = kind),
        )
        return response.cosersloveText()
    }

    override val imageCounts = GalleryImageCounts(id)
    private val albumImageCache = LruCache<String, List<String>>(CACHE_ENTRIES)

    private companion object {
        const val TAG = "CosersloveSite"
        const val VIDEO_CURSOR = "sitemap"
        const val ALBUM_CURSOR = "albums"
        const val PAGE_CONCURRENCY = 3
        const val SEARCH_TITLE = "搜索"
        const val RETRY_DELAY_MS = 250L
        const val CACHE_ENTRIES = 32
    }
}

internal fun SiteHttpResponse.cosersloveText(optional: Boolean = false): String {
    val id = SiteId.RETIRED_COSERSLOVE
    val text = bodyText()
    val jsonBody = header("Content-Type")?.contains("json", ignoreCase = true) == true ||
        text.trimStart().let { it.startsWith("{") || it.startsWith("[") }
    val challenge = isSharedChallengeHtml(
        body = if (jsonBody) "" else text.take(4096),
        cfMitigatedHeader = header("cf-mitigated"),
    )
    if (challenge) throw SiteException.Forbidden(true, "CosersLove 访问受限", id)
    if (isSuccessful) return text
    if (optional && code == 404) return ""
    throwIfNotSuccessful(
        siteId = id,
        displayName = "CosersLove",
        bodyText = text,
        challengeDetector = { _, _ -> false },
        customError = { code, _, _ ->
            when (code) {
                403 -> SiteException.Forbidden(false, "CosersLove 访问受限", id)
                404 -> SiteException.NotFound("CosersLove 资源不存在或已删除", id)
                429 -> SiteException.RateLimited(siteId = id)
                in 400..499 -> SiteException.ParseError("CosersLove 请求被拒绝（HTTP $code）", id)
                else -> SiteException.Network("CosersLove 请求失败（HTTP $code）", id)
            }
        },
    )
    return text
}
