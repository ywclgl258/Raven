package com.raven.app.sites.comic

import com.raven.app.core.model.AdvancedFilterField
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.ReaderMenuLayout
import com.raven.app.core.model.ReaderSection
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.model.WorkLayout
import com.raven.app.core.sitespi.AuthProvider
import com.raven.app.core.sitespi.CopyCommentFeed
import com.raven.app.core.sitespi.DirectorySource
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.GallerySource
import com.raven.app.core.sitespi.HostRouter
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.SeriesSource
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteSessionStore
import com.raven.app.core.sitespi.WorkCommentPage
import com.raven.app.core.sitespi.WorkCommentSource
import com.raven.app.core.sitespi.WorkFeatures
import com.raven.app.core.sitespi.safeObject
import com.raven.app.core.sitespi.safeString
import com.raven.app.core.sitespi.withAccountLists
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/**
 * 拷贝漫画 (`SiteId.MANGACOPY`) 连载漫画插件。
 *
 * 深度参考官方 Android 3.1.1 客户端、caolib/kira 与 copymanga-copy20 抗限流架构：
 * 1. 官方 App 签名通道：携带 `COPY/<version>`、`versioncode`、`platform=3`、`device`、`pseudoid`、
 *    `umstring`、`dt` 与 `X-Auth-Timestamp` / `X-Auth-Signature`（HMAC-SHA256），
 *    并通过 `/api/v3/system/network2` 与 `/api/v3/system/appVersion/last` 懒刷新动态线路与版本；
 * 2. 多节点健康路由：`MirrorLeaseRouter` 管理拷贝 API 节点与热辣兜底节点；
 * 3. 三级防风控兜底链（对抗第三方 210 限制与单点限流）：
 *    - 详情/章节：拷贝签名 API（多节点重试） -> 热辣同源 API 集群；
 *    - 章节图页：拷贝 `/chapter2/`（按 `words` 重排）-> 拷贝 `/chapter/` -> 热辣 `/chapter/` -> 桌面 HTML AES-CBC；
 * 4. 内存 LRU+TTL 缓存详情、章节目录与图页列表，减少重复请求触发风控。
 */
class MangacopySitePlugin @JvmOverloads constructor(
    httpClient: HttpClientAdapter,
    sessionStore: SiteSessionStore? = null,
    clockMs: () -> Long = System::currentTimeMillis,
) : SitePlugin {

    override val descriptor: SiteDescriptor = DESCRIPTOR

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val apiTransport = CopyApiTransport(httpClient, sessionStore, json, descriptor.displayName)
    private val copyApp = CopyAppApiStrategy(httpClient, sessionStore, json, clockMs, descriptor.displayName, apiTransport)
    private val hotFallback = CopyHotFallbackStrategy(httpClient, apiTransport, clockMs)
    private val topics = MangacopyTopics(descriptor, httpClient)
    override val directorySource: DirectorySource = topics
    private val catalog = CopyCatalogSource(
        descriptor, clockMs, ::apiCopyOrHot, topics,
        feed = { path, query -> apiDecoded(path, query) { it.feed(descriptor) } },
        legacyFeed = { path, query -> apiDecoded(path, query, maxAttempts = 1) { it.feed(descriptor) } },
        home = {
            copyApp.requestDecoded(
                "h5/homeIndex2", listOf("platform" to "3"), allowDynamicRefresh = true, maxAttempts = 2,
            ) { it.home(descriptor) }
        },
    )
    private val chapterImages = MangacopyChapterImageLoader(
        copyApp = copyApp,
        hotFallback = hotFallback,
        desktopHtml = CopyDesktopHtmlStrategy(httpClient, json),
        clockMs = clockMs,
    )

    override val hostRouter: HostRouter = copyApp.hostRouter
    override val accountWriter = copyApp.accountWriter
    override val authProvider: AuthProvider = copyApp
    override val feedSource: FeedSource = catalog.withAccountLists(descriptor, copyApp::accountPage)
    override val seriesSource: SeriesSource = catalog
    override val searchSource: SearchSource = catalog

    override val commentSource = WorkCommentSource { url, offset -> comments(url, offset) }

    private suspend fun comments(url: String, offset: Int, parent: String? = null): WorkCommentPage {
        val pathWord = extractPathWord(url)
            ?: throw SiteException.ParseError("无法识别漫画地址", siteId = id)
        val uuid = catalog.fetchComicDetailResults(pathWord).safeObject("comic")?.safeString("uuid").orEmpty()
        return CopyCommentFeed.COMIC.load(id, uuid, offset, parent, ::apiCopyOrHot)
    }

    override suspend fun workFeatures() = WorkFeatures(
        layout = WorkLayout(
            menu = ReaderMenuLayout(
                toolbar = listOf(
                    ReaderSection.CATALOG, ReaderSection.COMMENTS, ReaderSection.MODE,
                    ReaderSection.SPREAD, ReaderSection.SETTINGS,
                ),
            ),
            discussion = CopyCommentFeed.discussionLayout,
        ),
        comments = commentSource,
        interactions = copyApp.interactions { url, parent, offset -> comments(url, offset, parent) },
        chapterComments = WorkCommentSource { url, offset ->
            val uuid = parseChapterUuid(url)
                ?: throw SiteException.ParseError("无法识别本话地址", siteId = id)
            CopyCommentFeed.CHAPTER.load(id, uuid, offset, ::apiCopyOrHot)
        },
    )

    override val gallerySource: GallerySource = CopyHotGallerySource(
        CopyHotGallerySpec(
            siteId = SiteId.MANGACOPY,
            label = "拷贝漫画",
            descriptor = descriptor,
            chapterWebUrl = { pathWord, uuid -> "${descriptor.baseUrl}/comic/$pathWord/chapter/$uuid" },
            comicWebUrl = { pathWord -> "${descriptor.baseUrl}/comic/$pathWord" },
            fetchComicDetailResults = { pathWord -> catalog.fetchComicDetailResults(pathWord) },
            loadChapters = { pathWord, groups -> catalog.loadChapters(pathWord, groups) },
            loadChapterImages = { pathWord, uuid, forceReload ->
                chapterImages.load(pathWord, uuid, forceReload)
            },
            fetchComments = { uuid -> CopyCommentFeed.COMIC.load(id, uuid, 0, ::apiCopyOrHot) },
            extractPathWord = ::extractPathWord,
            parseChapterUuid = ::parseChapterUuid,
        ),
    )

    override val linkResolver: LinkResolver = MangacopyLinkResolver(
        descriptor = descriptor,
        extractPathWord = ::extractPathWord,
        parseChapterUuid = ::parseChapterUuid,
    )

    private suspend fun apiCopyOrHot(
        path: String,
        query: List<Pair<String, String>>,
    ): JsonObject = apiDecoded(path, query, decode = CopyResponse::results)

    private suspend fun <T> apiDecoded(
        path: String,
        query: List<Pair<String, String>>,
        maxAttempts: Int = Int.MAX_VALUE,
        decode: (CopyResponse) -> T,
    ): T {
        val copyError = try {
            return copyApp.requestDecoded(
                path, query, allowDynamicRefresh = true, maxAttempts = maxAttempts, decode = decode,
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (error: Exception) {
            error
        }

        // COPY's discovery, updates, recommendation positions and rankings are
        // source-specific. Only the ordinary shared list may use HOT as a mirror.
        if (path == "update/newest" || path == "recs" || path == "ranks" || path.startsWith("h5/")) throw copyError
        val shouldFallbackToHot = copyError is SiteException.Forbidden ||
            copyError is SiteException.RateLimited ||
            copyError is SiteException.Network ||
            copyError is SiteException.TlsError ||
            copyError is SiteException.NotFound
        if (!shouldFallbackToHot) throw copyError

        return try {
            val hotQuery = when (path) {
                "comics" -> query.filterNot { it.first == "platform" }
                "search/comic" -> query + ("_update" to "true")
                else -> query
            }
            hotFallback.requestDecoded(path, hotQuery, maxAttempts, decode)
        } catch (ce: CancellationException) {
            throw ce
        } catch (error: Exception) {
            if (error is SiteException.Cancelled) throw error
            if (copyError !== error) copyError.addSuppressed(error)
            throw copyError
        }
    }

    private fun extractPathWord(url: String): String? {
        val parsed = ComicUrl.parse(url) ?: return null
        val segments = parsed.pathSegments
        val comicIdx = segments.indexOf("comic")
        if (comicIdx >= 0 && comicIdx + 1 < segments.size) {
            return segments[comicIdx + 1].takeIf { it.isNotBlank() }
        }
        return null
    }

    private fun parseChapterUuid(url: String): String? {
        val parsed = ComicUrl.parse(url) ?: return null
        val segments = parsed.pathSegments
        val idx = segments.indexOf("chapter")
        return segments.getOrNull(idx + 1)?.takeIf { idx >= 0 && it.isNotBlank() }
    }

    companion object {
        val SITE_ID: SiteId = SiteId.MANGACOPY
        const val BASE_URL: String = "https://www.mangacopy.com"
        const val API_BASE: String = "https://api.copy202601.com/api/v3"

        val DESCRIPTOR: SiteDescriptor = SiteDescriptor(
            id = SITE_ID,
            displayName = "拷贝漫画",
            shortName = "拷贝",
            primaryKind = MediaKind.SERIAL_COMIC,
            supportedKinds = setOf(MediaKind.SERIAL_COMIC),
            defaultHost = "www.mangacopy.com",
            mirrorHosts = listOf(
                "copymanga.com", "www.copymanga.com", "www.copy4000.com",
                "copy4000.com", "www.copy5000.com", "copy5000.com",
                "www.copy3000.com", "copy3000.com", "copy20.com", "2025copy.com", "copymanga.fun",
            ),
            accessNote = "已启用官方 3.1.1 签名通道与多节点防限流兜底；支持可选账号登录",
            capabilities = setOf(
                SiteCapability.FEED,
                SiteCapability.EXPLORE,
                SiteCapability.DIRECTORY,
                SiteCapability.SEARCH,
                SiteCapability.TAGS,
                SiteCapability.AUTHORS,
                SiteCapability.COMMENTS,
                SiteCapability.AUTH,
                SiteCapability.MIRRORS,
                SiteCapability.LISTING_TAGS,
            ),
            feedSorts = listOf(FeedSort.NEWEST, FeedSort.POPULAR),
            sections = CopyHotApiSupport.CATALOG_SECTIONS + SiteSectionSpec("topics", "漫画专题", isDirectory = true),
            searchScopes = listOf(SearchScope.ALL, SearchScope.TAG, SearchScope.AUTHOR),
            supportedFilters = setOf(AdvancedFilterField.CATEGORY),
            networkProfile = SiteNetworkProfile(
                userAgent = SiteNetworkProfile.DEFAULT_MOBILE_UA,
                referer = "$BASE_URL/",
                mediaReferer = "$BASE_URL/",
                apiBase = API_BASE,
                apiHosts = (CopyHotApiSupport.COPY_API_HOSTS + CopyHotApiSupport.HOTMANGA_API_HOSTS).toSet(),
                mediaDomains = setOf(
                    "mangafunb.fun",
                    "mangafuna.xyz",
                    "mangafunc.fun",
                    "copy4000.com",
                    "copy5000.com",
                    "copy3000.com",
                    "2026copy.com",
                    "hotmangasg.com",
                    "hotmangasd.com",
                    "hotmangasf.com",
                    "manga2026.xyz",
                ),
                pageIntervalMs = 800L,
                imageIntervalMs = 150L,
            ),
            featuredSectionIds = listOf("latest", "rank_day", "finish", "recs"),
        )
    }
}
