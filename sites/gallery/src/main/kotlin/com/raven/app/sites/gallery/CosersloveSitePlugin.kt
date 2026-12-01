package com.raven.app.sites.gallery

import com.raven.app.core.common.log.LogRedactor
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.DirectoryEntry
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSection
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.HomeFeed
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.sitespi.DirectorySource
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.GallerySource
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.LruCache
import com.raven.app.core.sitespi.RequestSessionScope
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRequestKind
import java.util.Locale
import org.jsoup.Jsoup
import org.jsoup.nodes.Document

/**
 * CosersLove (`https://coserslove.com`) photo/gallery plugin.
 *
 * Uses Strategy C1 (`SiteCapability.CHALLENGE_VERIFICATION`) for routes and AVIF media hosts
 * protected by Cloudflare challenges, and keeps `allowCookies = false` so OkHttp's account
 * `CookieJar` never overwrites the isolated `cf_clearance` header attached by
 * `SiteRequestHeaderInterceptor`.
 */
class CosersloveSitePlugin(
    private val httpClient: HttpClientAdapter,
) : SitePlugin, FeedSource, GallerySource, SearchSource, DirectorySource, LinkResolver {

    override val descriptor: SiteDescriptor = DESCRIPTOR
    override val feedSource: FeedSource = this
    override val gallerySource: GallerySource = this
    override val searchSource: SearchSource = this
    override val directorySource: DirectorySource = this
    override val linkResolver: LinkResolver = this

    override val supportedScopes: Set<SearchScope> = descriptor.searchScopes.toSet()

    private val detailCache = LruCache<String, GalleryDetail>(maxEntries = DETAIL_CACHE_CAPACITY)

    // ---- FeedSource ----

    override suspend fun loadHome(language: ComicLanguage): HomeFeed {
        val request = FeedRequest(siteId = id, section = LATEST, language = language)
        val page = loadFeed(request)
        return HomeFeed(
            siteId = id,
            heroItems = page.items.take(5),
            sections = listOf(
                FeedSection(
                    id = LATEST,
                    title = LATEST_SECTION.title,
                    items = page.items,
                    seeAllRequest = request,
                ),
            ),
            primaryFeedPage = page,
            fromCache = page.fromCache,
        )
    }

    override suspend fun loadFeed(request: FeedRequest): FeedPage {
        if (!request.query.isNullOrBlank()) {
            return search(request)
        }
        val page = request.page.coerceAtLeast(1)
        val normalized = request.copy(page = page)
        val route = feedRoute(normalized)
            ?: throw SiteException.Unsupported("Cosers爱 当前列表路由暂不可用", id)
        val url = CosersloveParser.ORIGIN + route.path
        val (doc, fromCache) = fetchDocument(url)
        return CosersloveParser.parseListing(
            document = doc,
            descriptor = descriptor,
            page = page,
            expectedBasePath = route.basePath,
            fromCache = fromCache,
            title = feedTitle(normalized),
        )
    }

    // ---- SearchSource ----

    override suspend fun search(request: FeedRequest): FeedPage {
        val trimmed = request.query?.trim().orEmpty()
        if (trimmed.isEmpty()) {
            return FeedPage(items = emptyList())
        }
        val page = request.page.coerceAtLeast(1)
        if (request.scope == SearchScope.AUTHOR && CosersloveParser.isUuid(trimmed)) {
            return loadFeed(
                request.copy(
                    section = COSER,
                    category = trimmed.lowercase(Locale.ROOT),
                    query = null,
                    page = page,
                ),
            )
        }
        val encodedQuery = HtmlUrlCleaner.encodeQueryParam(trimmed)
        val path = if (page > 1) {
            "/search?q=$encodedQuery&page=$page"
        } else {
            "/search?q=$encodedQuery"
        }
        val (doc, fromCache) = fetchDocument(CosersloveParser.ORIGIN + path)
        return CosersloveParser.parseListing(
            document = doc,
            descriptor = descriptor,
            page = page,
            expectedBasePath = "/search",
            fromCache = fromCache,
            allowEmptyMainSearch = true,
            title = "搜索：$trimmed",
        )
    }

    // ---- GallerySource ----

    override suspend fun loadGalleryDetail(url: String): GalleryDetail {
        val (albumId, canonicalUrl) = parseAlbumReference(url)
            ?: throw SiteException.ParseError("无法识别 Cosers爱 图集地址", id)
        val (firstDoc, _) = fetchDocument(canonicalUrl)
        val parsed = CosersloveParser.parseAlbumDetailPage(
            document = firstDoc,
            albumId = albumId,
            canonicalUrl = canonicalUrl,
            descriptor = descriptor,
        )

        val finalDetail = if (parsed.extraPageUrls.isEmpty()) {
            parsed.detail
        } else {
            val urls = parsed.extraPageUrls.toSortedMap()
            val imagesByPage = sortedMapOf<Int, List<CosersloveParser.ParsedAlbumImage>>()
            while (true) {
                if (urls.lastKey() > MAX_ALBUM_CONTENT_PAGES) {
                    throw SiteException.ParseError("图集超过 $MAX_ALBUM_CONTENT_PAGES 个内容分页", id)
                }
                val (number, url) = urls.entries.firstOrNull { it.key !in imagesByPage } ?: break
                val (doc, _) = fetchDocument(url)
                val images = CosersloveParser.extractAlbumImagesFromPage(doc, albumId)
                if (images.isEmpty()) throw SiteException.ParseError("图集第 $number 个内容分页没有图片", id)
                imagesByPage[number] = images
                for ((linkedPage, linkedUrl) in CosersloveAlbumParser.extractAdditionalAlbumPageUrls(doc, albumId)) {
                    urls.putIfAbsent(linkedPage, linkedUrl)
                }
            }
            if (imagesByPage.size != urls.lastKey() - 1) {
                throw SiteException.ParseError("图集内容分页不完整，请重试", id)
            }
            val merged = LinkedHashMap<String, GalleryPage>()
            parsed.detail.pages.forEach { p -> merged.putIfAbsent(p.imageUrl, p) }
            for (extraImages in imagesByPage.values) {
                for (img in extraImages) {
                    merged.putIfAbsent(
                        img.imageUrl,
                        GalleryPage(
                            index = merged.size + 1,
                            pageUrl = "$canonicalUrl#p=${merged.size + 1}",
                            imageUrl = img.imageUrl,
                            thumbUrl = img.thumbUrl,
                            originalImageUrl = img.originalImageUrl,
                        ),
                    )
                }
            }
            val reindexed = merged.values.mapIndexed { idx, p ->
                val pageNum = idx + 1
                p.copy(index = pageNum, pageUrl = "$canonicalUrl#p=$pageNum")
            }
            parsed.detail.copy(
                item = parsed.detail.item.copy(pageCount = reindexed.size),
                pageCount = reindexed.size,
                pages = reindexed,
            )
        }

        detailCache.put(canonicalUrl, finalDetail)
        return finalDetail
    }

    override suspend fun loadGalleryPage(
        detail: GalleryDetail,
        pageIndex: Int,
        forceReload: Boolean,
    ): GalleryPage {
        if (pageIndex < 1) {
            throw SiteException.ParseError("图集页码无效：$pageIndex", id)
        }
        if (!forceReload) {
            detail.pages.getOrNull(pageIndex - 1)?.takeIf { it.imageUrl.isNotBlank() }?.let { return it }
        }
        val fresh = loadGalleryDetail(detail.item.url)
        return fresh.pages.getOrNull(pageIndex - 1)
            ?: throw SiteException.ParseError("图集第 $pageIndex 页不存在", id)
    }

    override suspend fun resolvePageImage(
        pageUrl: String,
        preferOriginal: Boolean,
        forceReload: Boolean,
    ): GalleryPage {
        val uri = GalleryUrlUtils.parseUri(pageUrl)
            ?: throw SiteException.ParseError("无法识别 Cosers爱 图页地址", id)
        val (_, canonicalUrl) = parseAlbumReference(pageUrl)
            ?: throw SiteException.ParseError("无法识别 Cosers爱 图集地址", id)
        val pageIndex = CosersloveParser.parsePageFragment(uri.rawFragment) ?: 1
        val detail = if (forceReload) {
            loadGalleryDetail(canonicalUrl)
        } else {
            detailCache.get(canonicalUrl) ?: loadGalleryDetail(canonicalUrl)
        }
        return detail.pages.getOrNull(pageIndex - 1)
            ?: throw SiteException.ParseError("图集第 $pageIndex 页不存在", id)
    }

    // ---- DirectorySource ----

    override suspend fun loadDirectory(
        section: String,
        page: Int,
        query: String?,
    ): List<DirectoryEntry> {
        val normalizedSection = section.trim().lowercase(Locale.ROOT)
        if (normalizedSection !in DIRECTORY_SECTION_IDS) {
            throw SiteException.Unsupported("Cosers爱 不支持目录分区：$section", id)
        }
        val safePage = page.coerceAtLeast(1)
        val path = if (safePage > 1) "/$normalizedSection/page/$safePage" else "/$normalizedSection"
        val (doc, _) = fetchDocument(CosersloveParser.ORIGIN + path)
        val entries = CosersloveParser.parseDirectory(doc, normalizedSection, descriptor)
        val needle = query?.trim().orEmpty()
        if (needle.isEmpty()) return entries
        return entries.filter { entry ->
            entry.title.contains(needle, ignoreCase = true) ||
                entry.id.contains(needle, ignoreCase = true)
        }
    }

    override fun directorySections(): List<SiteSectionSpec> = DIRECTORY_SECTIONS

    // ---- LinkResolver ----

    override fun canHandle(url: String): Boolean = resolve(url) != null

    override fun canonicalize(url: String): String? = when (val link = resolve(url)) {
        is ResolvedLink.Gallery -> link.canonicalUrl
        is ResolvedLink.Directory -> link.canonicalUrl
        is ResolvedLink.Feed -> {
            val req = link.request
            val query = req.query?.trim().orEmpty()
            if (query.isNotEmpty()) {
                val encoded = HtmlUrlCleaner.encodeQueryParam(query)
                if (req.page > 1) "${CosersloveParser.ORIGIN}/search?q=$encoded&page=${req.page}"
                else "${CosersloveParser.ORIGIN}/search?q=$encoded"
            } else {
                feedRoute(req)?.path?.let { CosersloveParser.ORIGIN + it }
            }
        }
        else -> null
    }

    override fun resolve(url: String): ResolvedLink? {
        val uri = GalleryUrlUtils.parseUri(url) ?: return null
        if (!uri.scheme.equals("https", ignoreCase = true) ||
            !descriptor.matchesHost(uri.host.orEmpty()) ||
            uri.rawUserInfo != null ||
            (uri.port != -1 && uri.port != 443)
        ) return null

        val rawPath = uri.rawPath.orEmpty()
        val trimmedPath = rawPath.removeSuffix("/")

        // 1. Album detail: /album/{uuid}[#p=N]
        CosersloveParser.extractAlbumIdFromPath(rawPath)?.let { albumId ->
            val pageIndex = CosersloveParser.parsePageFragment(uri.rawFragment)
            return ResolvedLink.Gallery(
                siteId = id,
                id = albumId,
                canonicalUrl = "${CosersloveParser.ORIGIN}/album/$albumId",
                pageIndex = pageIndex,
            )
        }

        // 2. Directory roots: /cosers, /categories, /tags
        val dirCandidate = trimmedPath.removePrefix("/").lowercase(Locale.ROOT)
        if (dirCandidate in DIRECTORY_SECTION_IDS) {
            return ResolvedLink.Directory(
                siteId = id,
                section = dirCandidate,
                canonicalUrl = "${CosersloveParser.ORIGIN}/$dirCandidate",
            )
        }

        // 3. Search: /search?q=...[&page=N]
        if (trimmedPath.equals("/search", ignoreCase = true)) {
            val query = GalleryUrlUtils.queryParameter(uri, "q")?.trim().orEmpty()
            if (query.isEmpty()) return null
            val page = GalleryUrlUtils.queryParameter(uri, "page")?.toIntOrNull()?.coerceAtLeast(1) ?: 1
            return ResolvedLink.Feed(FeedRequest(siteId = id, query = query, page = page))
        }

        // 4. Feed & collection listings
        return feedRequestFor(uri)?.let { ResolvedLink.Feed(it) }
    }

    // ---- Internal Helpers ----

    private suspend fun fetchDocument(url: String): Pair<Document, Boolean> {
        val response = httpClient.execute(
            SiteHttpRequest(
                url = url,
                siteId = id,
                kind = SiteRequestKind.PAGE,
                followRedirects = true,
                allowCookies = false,
                allowCache = false,
                allowRetry = false,
                sessionScope = RequestSessionScope.SITE,
            ),
        )
        val body = response.bodyText()
        val safeUrl = LogRedactor.redactUrl(url)
        val challenged = GalleryUrlUtils.isChallengeHtml(body, response.header("cf-mitigated"))
        if (challenged || response.code == 403) {
            RavenLog.w(LOG_TAG, "HTTP ${response.code} challenge=$challenged url=$safeUrl")
            throw SiteException.Forbidden(
                isChallenge = challenged,
                message = if (challenged) {
                    "Cosers爱 触发 Cloudflare 安全验证，请点击「打开安全验证」手动完成"
                } else {
                    "访问被拒绝 (HTTP 403)"
                },
                siteId = id,
            )
        }
        when (response.code) {
            401 -> {
                RavenLog.w(LOG_TAG, "HTTP 401 url=$safeUrl")
                throw SiteException.AuthRequired("需要登录验证 (HTTP 401)", id)
            }
            404 -> {
                RavenLog.w(LOG_TAG, "HTTP 404 url=$safeUrl")
                throw SiteException.NotFound("目标内容不存在 (HTTP 404)", id)
            }
            429 -> {
                RavenLog.w(LOG_TAG, "HTTP 429 url=$safeUrl")
                throw SiteException.RateLimited(
                    response.retryAfterSeconds,
                    "请求过于频繁，请稍后重试 (HTTP 429)",
                    id,
                )
            }
        }
        if (!response.isSuccessful) {
            RavenLog.w(LOG_TAG, "HTTP ${response.code} url=$safeUrl")
            throw SiteException.Network("Cosers爱 请求失败 (HTTP ${response.code})", id)
        }
        val baseUri = response.finalUrl.takeIf { it.isNotBlank() } ?: url
        return Jsoup.parse(body, baseUri) to response.fromCache
    }

    private fun parseAlbumReference(rawUrl: String): Pair<String, String>? {
        val uri = GalleryUrlUtils.parseUri(rawUrl) ?: return null
        if (!uri.scheme.equals("https", ignoreCase = true) ||
            !descriptor.matchesHost(uri.host.orEmpty()) ||
            uri.rawUserInfo != null ||
            (uri.port != -1 && uri.port != 443)
        ) return null
        val albumId = CosersloveParser.extractAlbumIdFromPath(uri.rawPath.orEmpty()) ?: return null
        return albumId to "${CosersloveParser.ORIGIN}/album/$albumId"
    }

    private data class FeedRoute(
        val path: String,
        val basePath: String,
    )

    private fun feedRequestFor(uri: java.net.URI): FeedRequest? {
        val rawPath = uri.rawPath.orEmpty()
        CosersloveParser.pageNumber(rawPath)?.let { return FeedRequest(id, section = LATEST, page = it) }
        val (basePathRaw, trailingPage) = CosersloveParser.splitTrailingPage(rawPath.removeSuffix("/"))
        val page = trailingPage ?: GalleryUrlUtils.queryParameter(uri, "page")?.toIntOrNull()?.coerceAtLeast(1) ?: 1
        val path = basePathRaw.removeSuffix("/")

        if (path.isEmpty() || path == "/") return FeedRequest(id, section = LATEST, page = page)
        if (path == "/games") return FeedRequest(id, section = GAMES, page = page)
        if (path == "/albums/with-video") return FeedRequest(id, section = WITH_VIDEO, page = page)

        val section = path.substringAfter('/').substringBefore('/')
        if (section !in FILTER_SECTIONS) return null
        val segment = path.substringAfter("/$section/", "")
        if (segment.isEmpty() || '/' in segment) return null
        val category = HtmlUrlCleaner.decodeUrlComponent(segment.replace("+", "%2B"))
        val request = FeedRequest(id, section = section, category = category, page = page)
        return request.takeIf { feedRoute(it) != null }
    }

    private fun feedRoute(request: FeedRequest): FeedRoute? {
        if (!request.query.isNullOrBlank()) return null
        val page = request.page.coerceAtLeast(1)
        val category = request.category.orEmpty()
        val section = request.section ?: if (category.isEmpty()) LATEST else CATEGORY
        val basePath = when (section) {
            LATEST -> if (category.isEmpty()) "/" else return null
            WITH_VIDEO -> if (category.isEmpty()) "/albums/with-video" else return null
            GAMES -> if (category.isEmpty()) "/games" else return null
            CATEGORY, TAG -> category.takeIf(::isSlug)?.let { "/$section/${HtmlUrlCleaner.encodePathSegment(it)}" }
                ?: return null
            COSER -> category.takeIf(CosersloveParser::isUuid)?.let { "/coser/${it.lowercase(Locale.ROOT)}" }
                ?: return null
            else -> return null
        }
        val path = when {
            page <= 1 -> basePath
            basePath == "/" -> "/page/$page"
            else -> "$basePath/page/$page"
        }
        return FeedRoute(path = path, basePath = basePath)
    }

    private fun feedTitle(request: FeedRequest): String? = when (request.section) {
        LATEST -> LATEST_SECTION.title
        WITH_VIDEO -> WITH_VIDEO_SECTION.title
        GAMES -> GAMES_SECTION.title
        CATEGORY -> request.category?.takeIf { it.isNotBlank() }?.let { "分类：$it" }
        TAG -> request.category?.takeIf { it.isNotBlank() }?.let { "标签：#$it" }
        COSER -> request.category?.takeIf { it.isNotBlank() }?.let { "Coser 作品" }
        else -> null
    }

    private fun isSlug(value: String): Boolean = value.isNotBlank() && value != "." && value != ".." &&
        value.none { it == '/' || it == '\\' || it.isISOControl() }

    companion object {
        private const val LOG_TAG = "CosersLove"
        private const val DETAIL_CACHE_CAPACITY = 16
        private const val MAX_ALBUM_CONTENT_PAGES = 20

        private const val LATEST = "latest"
        private const val WITH_VIDEO = "with-video"
        private const val GAMES = "games"
        private const val CATEGORY = "category"
        private const val TAG = "tag"
        private const val COSER = "coser"

        private const val DIR_COSERS = "cosers"
        private const val DIR_CATEGORIES = "categories"
        private const val DIR_TAGS = "tags"

        private val FILTER_SECTIONS = setOf(CATEGORY, TAG, COSER)
        private val DIRECTORY_SECTION_IDS = setOf(DIR_COSERS, DIR_CATEGORIES, DIR_TAGS)

        private val LATEST_SECTION = SiteSectionSpec(LATEST, "最新图集", mediaKind = MediaKind.PHOTO)
        private val WITH_VIDEO_SECTION = SiteSectionSpec(
            WITH_VIDEO,
            "含视频图集",
            subtitle = "带短视频的写真合集",
            mediaKind = MediaKind.PHOTO,
        )
        private val GAMES_SECTION = SiteSectionSpec(
            GAMES,
            "发现精选",
            subtitle = "精选二次元与游戏写真",
            mediaKind = MediaKind.PHOTO,
        )
        private val DIRECTORY_SECTIONS = listOf(
            SiteSectionSpec(DIR_COSERS, "Coser 目录", subtitle = "按出镜 Coser 浏览", mediaKind = MediaKind.PHOTO, isDirectory = true),
            SiteSectionSpec(DIR_CATEGORIES, "分类目录", subtitle = "按作品与角色分类浏览", mediaKind = MediaKind.PHOTO, isDirectory = true),
            SiteSectionSpec(DIR_TAGS, "标签目录", subtitle = "按主题标签浏览", mediaKind = MediaKind.PHOTO, isDirectory = true),
        )

        val DESCRIPTOR = SiteDescriptor(
            id = SiteId.COSERSLOVE,
            displayName = "Cosers爱",
            shortName = "CosersLove",
            primaryKind = MediaKind.PHOTO,
            defaultHost = CosersloveParser.HOST,
            capabilities = setOf(
                SiteCapability.FEED,
                SiteCapability.EXPLORE,
                SiteCapability.SEARCH,
                SiteCapability.DIRECTORY,
                SiteCapability.TAGS,
                SiteCapability.AUTHORS,
                SiteCapability.RELATED,
                SiteCapability.ORIGINAL_IMAGES,
                SiteCapability.CHALLENGE_VERIFICATION,
            ),
            accessNote = "部分页面与高清图片受 Cloudflare 安全验证保护，遇到验证提示时点击「打开安全验证」手动完成即可。",
            sections = listOf(LATEST_SECTION, WITH_VIDEO_SECTION, GAMES_SECTION) + DIRECTORY_SECTIONS,
            searchScopes = listOf(SearchScope.ALL, SearchScope.TAG, SearchScope.AUTHOR),
            networkProfile = SiteNetworkProfile(
                userAgent = SiteNetworkProfile.DEFAULT_MOBILE_UA,
                referer = "${CosersloveParser.ORIGIN}/",
                mediaReferer = "${CosersloveParser.ORIGIN}/",
                mediaDomains = setOf(CosersloveParser.MEDIA_HOST),
                pageIntervalMs = 600L,
                imageIntervalMs = 150L,
            ),
        )
    }
}
