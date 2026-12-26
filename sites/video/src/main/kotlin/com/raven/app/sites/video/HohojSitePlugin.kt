package com.raven.app.sites.video

import com.raven.app.core.common.SearchQueryProfile
import com.raven.app.core.common.SearchScriptHint
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.DirectoryEntry
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.HomeFeed
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.sitespi.DirectorySource
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.LruCache
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SitePageParser
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.VideoSource
import com.raven.app.core.sitespi.filterDirectory
import com.raven.app.core.sitespi.numberedFeedPage
import java.io.EOFException
import java.io.IOException
import java.net.URI
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

class HohojSitePlugin(private val http: HttpClientAdapter) : SitePlugin {
    override val descriptor: SiteDescriptor = DESCRIPTOR

    override val feedSource: FeedSource = object : FeedSource {
        override suspend fun loadHome(language: ComicLanguage): HomeFeed {
            val request = FeedRequest(siteId = id, section = HOME.id)
            return VideoSiteSupport.buildHomeFeed(id, HOME.title, loadFeed(request), request)
        }

        override suspend fun loadFeed(request: FeedRequest): FeedPage {
            val category = HohojParser.categoryFromKey(request.category)
            val url = feedUrl(request, category)
            val (response, html, frame) = VideoSiteHttp.fetchHtml(
                http, id, url, recognizesPage = HohojParser::recognizesPage, parser = VideoBrowse.Hohoj.listingParser,
            )
            val native = HohojParser.browse(html, url, frame)
                ?: throw SiteException.ParseError("HohoJ 未返回可识别的影片列表", siteId = id)
            return numberedFeedPage(
                items = native.items,
                page = request.page,
                lastPage = native.pages,
                title = request.query?.trim()?.takeIf { it.isNotEmpty() }
                    ?: category?.name
                    ?: descriptor.sections.firstOrNull { it.id == request.section }?.title
                    ?: HOME.title,
                fromCache = response.fromCache,
            )
        }

        override fun supportedSorts(request: FeedRequest): List<FeedSort> = when {
            !request.query.isNullOrBlank() -> listOf(FeedSort.DEFAULT, FeedSort.NEWEST)
            request.section == LATEST.id -> listOf(FeedSort.NEWEST)
            request.section in TYPES -> listOf(FeedSort.DEFAULT, FeedSort.NEWEST)
            else -> listOf(FeedSort.DEFAULT)
        }
    }

    override val searchSource: SearchSource = object : SearchSource {
        override val searchQueryProfile = SearchQueryProfile(enabled = true, scriptHint = SearchScriptHint.ZH_HANT)
        override suspend fun search(request: FeedRequest): FeedPage = feedSource.loadFeed(request)
        override fun supportedSearchSorts(scope: SearchScope): List<FeedSort> =
            listOf(FeedSort.DEFAULT, FeedSort.NEWEST)
    }

    override val directorySource: DirectorySource = object : DirectorySource {
        private val cache = LruCache<String, List<DirectoryEntry>>(maxEntries = 2, ttlMs = 15 * 60_000L)

        override fun loadedOnly(section: String) = section == CATEGORIES.id
        override fun filterLoadedPages(section: String) = section == MODELS.id

        override suspend fun loadDirectory(section: String, page: Int, query: String?): List<DirectoryEntry> {
            if (section == MODELS.id) {
                val url = modelsUrl(page)
                val entries = cache.getOrPutSuspend(url) {
                    val source = try {
                        http.fetchVideoPage(
                            descriptor, url, true, HohojParser::recognizesPage,
                            acceptsUrl = { HohojParser.siteUri(it)?.rawPath == "/all_models" },
                            allowCookies = false,
                        )
                    } catch (e: SiteException.NotFound) {
                        if (page > 1) return@getOrPutSuspend emptyList()
                        throw e
                    }
                    val rows = source.directoryCards(17, descriptor) { href, title, image, _ ->
                        HohojParser.modelEntry(href, title, image)
                    }
                    if (rows.isEmpty() && page == 1) throw SiteException.ParseError("HohoJ 未识别演员目录", id)
                    rows
                }
                return entries.filterDirectory(query)
            }
            if (section != CATEGORIES.id || page > 1) return emptyList()
            val entries = cache.getOrPutSuspend(section) {
                val (_, html, frame) = VideoSiteHttp.fetchHtml(
                    http, id, "$BASE_URL/", recognizesPage = HohojParser::recognizesPage,
                    parser = HohojParser.categoriesParser,
                )
                HohojParser.nativeCategories(html, frame)
                    ?: throw SiteException.ParseError("HohoJ 分类页无法解析", siteId = id)
            }
            return entries.filterDirectory(query, includeId = false)
        }

        override fun directorySections(): List<SiteSectionSpec> = listOf(CATEGORIES, MODELS)
    }

    override val videoSource: VideoSource = object : VideoSource {
        override suspend fun loadVideoDetail(url: String): VideoDetail {
            val videoId = HohojParser.videoId(HohojParser.siteUri(VideoSiteSupport.resolveAbsolute(BASE_URL, url)))
                ?: throw SiteException.ParseError("无法识别 HohoJ 作品地址", siteId = id)
            val detail = loadPlaybackPage("/video", videoId, allowCache = true)
            val fields = HohojParser.nativeFields(detail)
                ?: throw SiteException.ParseError("HohoJ 详情页无法解析", siteId = id)
            val iframe = VideoSiteSupport.resolveAbsolute(BASE_URL, fields.iframe)
            if (HohojParser.playbackId(iframe, "/embed") != videoId) {
                throw SiteException.ParseError("HohoJ 播放器地址无效", siteId = id)
            }
            val embed = loadPlaybackPage("/embed", videoId, allowCache = false)
            val stream = HohojParser.nativeStream(embed)
                ?: throw SiteException.ParseError("HohoJ 播放器未返回有效的 HLS 地址", siteId = id)
            return HohojParser.nativeDetail(fields, videoId, stream)
        }
    }

    private suspend fun loadPlaybackPage(path: String, videoId: String, allowCache: Boolean): VideoHtmlPage {
        val url = "$BASE_URL$path?id=$videoId"
        val request = SiteHttpRequest(
            url = url,
            siteId = id,
            followRedirects = false,
            allowCookies = false,
            allowCache = allowCache,
        )
        val parser = if (path == "/video") checkNotNull(VideoBrowse.Hohoj.detailParser) else HohojParser.streamParser
        val result = try {
            playbackRequest(request, parser)
        } catch (error: SiteException.Network) {
            val interrupted = generateSequence<Throwable>(error) { it.cause }.take(6).any { it is EOFException }
            if (!interrupted) throw error
            currentCoroutineContext().ensureActive()
            playbackRequest(request.copy(allowCache = false), parser)
        }
        val response = result.response
        val html = VideoSiteSupport.ensureSuccess(response, id)
        if (HohojParser.playbackId(response.finalUrl, path) != videoId) {
            throw SiteException.ParseError("HohoJ 播放页地址与作品不匹配", siteId = id)
        }
        return VideoHtmlPage(html, url, response.fromCache, result.parsedFrame)
    }

    private suspend fun playbackRequest(request: SiteHttpRequest, parser: SitePageParser) = try {
        parser.fetch(http, request)
    } catch (error: IOException) {
        throw SiteException.Network("HohoJ 播放页请求失败", siteId = id, cause = error)
    }

    override val linkResolver: LinkResolver = object : LinkResolver {
        override fun canHandle(url: String): Boolean = HohojParser.siteUri(url) != null

        override fun canonicalize(url: String): String? = when (val link = resolve(url)) {
            is ResolvedLink.Video -> link.canonicalUrl
            is ResolvedLink.Directory -> link.canonicalUrl
            is ResolvedLink.Feed -> feedUrl(link.request, HohojParser.categoryFromKey(link.request.category))
            else -> null
        }

        override fun resolve(url: String): ResolvedLink? {
            val uri = HohojParser.siteUri(url) ?: return null
            HohojParser.videoId(uri)?.let { videoId ->
                return ResolvedLink.Video(id, videoId, HohojParser.videoUrl(videoId))
            }
            if (uri.rawPath == "/all_models") {
                val page = VideoSiteSupport.queryParam(uri, "p")?.toIntOrNull() ?: 1
                return ResolvedLink.Directory(id, MODELS.id, modelsUrl(page))
            }
            return feedRequest(uri)?.let(ResolvedLink::Feed)
        }
    }

    private fun feedRequest(uri: URI): FeedRequest? {
        val params = VideoSiteSupport.parseQueryParams(uri)
        val page = params["p"]?.singleOrNull()?.toIntOrNull()?.coerceAtLeast(1) ?: 1
        val request = FeedRequest(id, page = page)
        return when (uri.rawPath.orEmpty().ifEmpty { "/" }) {
            "/" -> request.copy(section = HOME.id)
            "/main_ctg" -> HohojParser.categoryFromUri(uri)?.let { request.copy(category = it.key) }
            "/model" -> HohojParser.categoryFromUri(uri, model = true)?.let {
                request.copy(section = "model", category = it.key)
            }
            "/search" -> {
                val text = params["text"]?.singleOrNull()?.trim()?.takeIf { it.isNotEmpty() }
                val type = params["type"]?.singleOrNull()?.takeIf { it in TYPES }
                val latest = params["order"]?.singleOrNull() == "latest"
                if (text == null && type == null && !latest) return null
                request.copy(
                    section = type ?: LATEST.id.takeIf { latest },
                    query = text,
                    sort = if (latest) FeedSort.NEWEST else FeedSort.DEFAULT,
                )
            }
            else -> null
        }
    }

    companion object {
        const val BASE_URL = HohojParser.BASE_URL
        private val HOME = SiteSectionSpec("home", "为你推荐", defaultSort = FeedSort.DEFAULT)
        private val LATEST = SiteSectionSpec("latest", "最近更新")
        private val CATEGORIES = SiteSectionSpec("categories", "分类", isDirectory = true)
        private val MODELS = SiteSectionSpec("models", "演员索引", isDirectory = true)
        private fun modelsUrl(page: Int) = if (page > 1) "$BASE_URL/all_models?p=$page" else "$BASE_URL/all_models"
        private val TYPES = mapOf(
            "uncensored" to "日本无码",
            "chinese" to "中文字幕",
            "censored" to "日本有码",
            "europe" to "欧美",
        )

        val DESCRIPTOR = SiteDescriptor(
            id = SiteId.HOHOJ,
            displayName = "HohoJ",
            primaryKind = MediaKind.VIDEO,
            defaultHost = HohojParser.HOST,
            capabilities = setOf(
                SiteCapability.FEED, SiteCapability.EXPLORE, SiteCapability.SEARCH,
                SiteCapability.DIRECTORY, SiteCapability.TAGS, SiteCapability.RELATED,
            ),
            feedSorts = listOf(FeedSort.DEFAULT, FeedSort.NEWEST),
            sections = listOf(HOME, LATEST) + TYPES.map { (type, title) ->
                SiteSectionSpec(type, title, defaultSort = FeedSort.DEFAULT, groupTitle = "类型")
            } + listOf(CATEGORIES, MODELS),
            networkProfile = SiteNetworkProfile(
                mediaDomains = HohojParser.streamHosts + HohojParser.IMAGE_HOST,
            ),
        )

        private fun feedUrl(request: FeedRequest, category: HohojParser.Category?): String {
            VideoFeedRoute.Hohoj.url(request, BASE_URL) {
                text(category?.id.orEmpty())
                text(category?.name.orEmpty())
            }?.let { return it }
            val text = request.query?.trim().orEmpty()
            val type = request.section?.takeIf { it in TYPES }
            val searchParams = buildList {
                if (type != null) add("type=$type")
                if (text.isNotEmpty()) add("text=${HtmlUrlCleaner.encodeQueryParam(text)}")
                if (request.section == LATEST.id || (category == null && request.sort == FeedSort.NEWEST)) {
                    add("order=latest")
                }
            }
            val url = when {
                text.isBlank() && category != null -> category.url(model = request.section == "model")
                searchParams.isNotEmpty() -> "$BASE_URL/search?${searchParams.joinToString("&")}"
                else -> "$BASE_URL/"
            }
            val separator = if ('?' in url) '&' else '?'
            return if (request.page > 1) "$url${separator}p=${request.page}" else url
        }
    }
}
