package com.raven.app.sites.gallery

import com.raven.app.core.common.SearchQueryProfile
import com.raven.app.core.common.SearchScriptHint
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.DirectoryEntry
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSection
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.HomeFeed
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.sitespi.DirectorySource
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.GallerySource
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.LruCache
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.SitePageParser
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.VideoSource
import com.raven.app.core.sitespi.filterDirectory
import com.raven.app.core.sitespi.htmlPageRequest
import com.raven.app.core.sitespi.throwIfNotSuccessful

class XxCosplaySitePlugin(
    private val httpClient: HttpClientAdapter,
) : SitePlugin, FeedSource, SearchSource, GallerySource, DirectorySource {
    override val descriptor: SiteDescriptor = DESCRIPTOR
    override val searchQueryProfile = SearchQueryProfile(enabled = true, scriptHint = SearchScriptHint.ENGLISH_DOMINANT)
    override val feedSource: FeedSource = this
    override val searchSource: SearchSource = this
    override suspend fun workFeatures() = mixedAlbumFeatures
    override val gallerySource: GallerySource = this
    override val directorySource: DirectorySource = this
    override val videoSource: VideoSource = object : VideoSource {
        override suspend fun loadVideoDetail(url: String): VideoDetail = resolveXxCosplayVideo(url)
    }
    override val linkResolver: LinkResolver = XxCosplayRoutes

    private val galleries = LruCache<String, GalleryDetail>(maxEntries = 16)

    override suspend fun loadHome(language: ComicLanguage): HomeFeed {
        val request = FeedRequest(siteId = id, section = XxCosplayRoutes.LATEST, language = language)
        val page = loadFeed(request)
        return HomeFeed(
            siteId = id,
            heroItems = page.items.take(5),
            sections = listOf(FeedSection(LATEST_SECTION.id, LATEST_SECTION.title, items = page.items, seeAllRequest = request)),
            primaryFeedPage = page,
            fromCache = page.fromCache,
        )
    }

    override suspend fun loadFeed(request: FeedRequest): FeedPage {
        val url = XxCosplayRoutes.feedUrl(request)
            ?: throw SiteException.Unsupported("XXCosplay 列表路由不可用", id)
        return XxCosplayParser.feed(fetchPage(url, parser = XxCosplayParser.feedParser), request)
    }

    override suspend fun search(request: FeedRequest): FeedPage {
        if (request.query.isNullOrBlank()) return FeedPage(items = emptyList())
        if (request.scope !in supportedScopes) {
            throw SiteException.Unsupported("XXCosplay 不支持此搜索范围", id)
        }
        return try {
            loadFeed(request)
        } catch (error: SiteException.NotFound) {
            FeedPage(items = emptyList(), title = request.query)
        }
    }

    override fun filterLoadedPages(section: String) = true

    override suspend fun loadDirectory(section: String, page: Int, query: String?): List<DirectoryEntry> {
        val url = XxCosplayRoutes.directoryUrl(section, page)
            ?: throw SiteException.Unsupported("XXCosplay 目录分区不可用", id)
        val source = try {
            fetchPage(url, parser = XxCosplayParser.directoryParser(section))
        } catch (error: SiteException.NotFound) {
            if (page > 1) return emptyList()
            throw error
        }
        val entries = XxCosplayParser.directory(source, section)
        return entries.filterDirectory(query)
    }

    override fun directorySections(): List<SiteSectionSpec> = DIRECTORY_SECTIONS

    override suspend fun loadGalleryDetail(url: String): GalleryDetail =
        fetchGallery(requireAlbum(url), allowCache = true)

    override suspend fun loadGalleryPage(detail: GalleryDetail, pageIndex: Int, forceReload: Boolean): GalleryPage {
        if (pageIndex < 1) throw SiteException.ParseError("图集页码无效 $pageIndex", id)
        if (!forceReload) {
            detail.pages.firstOrNull { it.index == pageIndex && it.imageUrl.isNotBlank() }?.let { return it }
        }
        return findPage(requireAlbum(detail.item.url), pageIndex, forceReload)
    }

    override suspend fun resolvePageImage(pageUrl: String, preferOriginal: Boolean, forceReload: Boolean): GalleryPage {
        val album = requireAlbum(pageUrl)
        return findPage(album, album.pageIndex ?: 1, forceReload)
    }

    private suspend fun findPage(album: ResolvedLink.Gallery, pageIndex: Int, forceReload: Boolean): GalleryPage {
        val detail = loadCachedOrFetchGallery(album, forceReload)
        return detail.pages.getOrNull(pageIndex - 1)
            ?: throw SiteException.ParseError("图集第 $pageIndex 页不存在", id)
    }

    internal suspend fun loadCachedOrFetchGallery(album: ResolvedLink.Gallery, forceReload: Boolean): GalleryDetail {
        if (forceReload) {
            return fetchGallery(album, allowCache = false)
        }
        return galleries.getOrPutSuspend(album.canonicalUrl) {
            XxCosplayParser.album(fetchPage(album.canonicalUrl), album).detail
        }
    }

    private suspend fun fetchGallery(album: ResolvedLink.Gallery, allowCache: Boolean): GalleryDetail {
        val page = fetchPage(album.canonicalUrl, allowCache)
        return XxCosplayParser.album(page, album).detail.also { galleries.put(album.canonicalUrl, it) }
    }

    private fun requireAlbum(url: String): ResolvedLink.Gallery =
        (linkResolver.resolve(url) as? ResolvedLink.Gallery)
            ?: throw SiteException.ParseError("无法识别 XXCosplay 图集地址", id)

    internal suspend fun fetchPage(
        url: String,
        allowCache: Boolean = true,
        parser: SitePageParser = XxCosplayParser.albumParser,
    ): XxArchivePage {
        val result = parser.fetch(httpClient, htmlPageRequest(url, descriptor, allowCache = allowCache))
        val response = result.response
        val body = response.bodyText()
        val challenged = GalleryUrlUtils.isChallengeHtml(body, response.header("cf-mitigated"))
        if (challenged) {
            throw SiteException.Forbidden(
                isChallenge = true,
                message = "XXCosplay 触发浏览器验证",
                siteId = id,
            )
        }
        response.throwIfNotSuccessful(
            siteId = id,
            displayName = "XXCosplay",
            bodyText = body,
            challengeDetector = { _, _ -> false },
            customError = { code, resp, _ ->
                when (code) {
                    401 -> SiteException.AuthRequired("XXCosplay 需要登录 (HTTP 401)", id)
                    403 -> SiteException.Forbidden(isChallenge = false, message = "XXCosplay 访问被拒绝 (HTTP 403)", siteId = id)
                    404 -> SiteException.NotFound("XXCosplay 页面不存在 (HTTP 404)", id)
                    429 -> SiteException.RateLimited(resp.retryAfterSeconds, "XXCosplay 请求过于频繁 (HTTP 429)", id)
                    else -> SiteException.Network("XXCosplay 请求失败 (HTTP $code)", id)
                }
            },
        )
        val finalUrl = response.finalUrl.ifBlank { url }
        if (XxCosplayRoutes.siteUri(finalUrl) == null) {
            throw SiteException.ParseError("XXCosplay 返回了无法识别的页面地址", id)
        }
        return XxArchivePage(body, finalUrl, response.fromCache, result.parsedFrame)
    }

    companion object {
        private val LATEST_SECTION = SiteSectionSpec(XxCosplayRoutes.LATEST, "最新作品", mediaKind = MediaKind.PHOTO)
        private val DIRECTORY_SECTIONS = listOf(
            SiteSectionSpec(XxCosplayRoutes.ARTISTS, "Coser 目录", mediaKind = MediaKind.PHOTO, isDirectory = true),
            SiteSectionSpec(XxCosplayRoutes.TAGS, "标签目录", mediaKind = MediaKind.PHOTO, isDirectory = true),
        )

        val DESCRIPTOR = SiteDescriptor(
            id = SiteId.XXCOSPLAY,
            displayName = "XXCosplay",
            primaryKind = MediaKind.PHOTO,
            supportedKinds = setOf(MediaKind.PHOTO, MediaKind.VIDEO),
            defaultHost = XxCosplayRoutes.HOST,
            capabilities = setOf(
                SiteCapability.FEED,
                SiteCapability.EXPLORE,
                SiteCapability.SEARCH,
                SiteCapability.DIRECTORY,
                SiteCapability.AUTHORS,
                SiteCapability.TAGS,
                SiteCapability.RELATED,
                SiteCapability.DUAL_MEDIA,
            ),
            sections = listOf(LATEST_SECTION) + DIRECTORY_SECTIONS,
            networkProfile = SiteNetworkProfile(
                referer = "${XxCosplayRoutes.ORIGIN}/",
                mediaReferer = "${XxCosplayRoutes.ORIGIN}/",
                mediaDomains = setOf(XxCosplayParser.MEDIA_HOST),
            ),
        )
    }
}
