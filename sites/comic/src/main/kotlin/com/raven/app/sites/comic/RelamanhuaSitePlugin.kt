package com.raven.app.sites.comic

import com.raven.app.core.model.AdvancedFilterField
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.sitespi.AuthProvider
import com.raven.app.core.sitespi.CopyCommentFeed
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.GallerySource
import com.raven.app.core.sitespi.HostRouter
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.LruCache
import com.raven.app.core.sitespi.MirrorHostGroup
import com.raven.app.core.sitespi.MirrorLeaseRouter
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.SeriesSource
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteSessionStore
import com.raven.app.core.sitespi.copyShelfWriter
import com.raven.app.core.sitespi.readCopyAccountList
import com.raven.app.core.sitespi.withAccountLists
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/**
 * 热辣漫画 (`SiteId.RELAMANHUA`) 连载漫画插件。
 *
 * 参考 `caolib/kira` 与 `keiyoushi/relamanhua` 协议实现：
 * - 多节点加权/故障租约路由 (`MirrorLeaseRouter` 覆盖 `mapi.hotmangas*.com` / `api.manga2026.xyz` / `mapi.fgjfghkk*.club`)
 * - 首页推荐 `/api/v3/h5/discoverIndex/freeComic`、作品列表、作者搜索、排名与全题材浏览
 * - 章节图页直出 JSON `/api/v3/comic/{path_word}/chapter/{uuid}?platform=3`
 * - 可选账号登录 (`POST /api/v3/login`)
 */
class RelamanhuaSitePlugin @JvmOverloads constructor(
    internal val httpClient: HttpClientAdapter,
    internal val sessionStore: SiteSessionStore? = null,
    private val clockMs: () -> Long = System::currentTimeMillis,
) : SitePlugin {

    internal val json = Json { ignoreUnknownKeys = true; isLenient = true }

    internal val apiRouter = MirrorLeaseRouter(
        hosts = CopyHotApiSupport.HOTMANGA_API_HOSTS,
        remoteHostGroup = MirrorHostGroup.API,
        clockMs = clockMs,
    )

    internal val detailCache = LruCache<String, JsonObject>(
        maxEntries = 64,
        ttlMs = DETAIL_CACHE_TTL_MS,
        clockMs = clockMs,
    )
    internal val chapterListCache = LruCache<String, List<CopyHotApiSupport.ChapterEntry>>(
        maxEntries = 64,
        ttlMs = DETAIL_CACHE_TTL_MS,
        clockMs = clockMs,
    )
    internal val chapterImageCache = LruCache<String, List<String>>(
        maxEntries = 128,
        ttlMs = CHAPTER_CACHE_TTL_MS,
        clockMs = clockMs,
    )

    override val descriptor: SiteDescriptor = DESCRIPTOR
    internal val apiTransport = CopyApiTransport(httpClient, sessionStore, json, descriptor.displayName, descriptor.id)
    internal val catalog = CopyCatalogFeedRequests(descriptor, ::api) { path, query ->
        apiDecoded(path, query) { it.feed(descriptor) }
    }

    override val hostRouter: HostRouter = apiRouter

    override val seriesSource: SeriesSource = relamanhuaSeriesSource(this)

    override val accountWriter = copyShelfWriter(
        id, sessionStore, httpClient, CopyHotApiSupport.HOTMANGA_API_HOSTS.first(),
        BASE_URL + WEB_COMIC_PREFIX, CopyHotApiSupport::buildHotmangaHeaders,
    )

    override val authProvider: AuthProvider = relamanhuaAuthProvider(this)

    override val feedSource: FeedSource = relamanhuaFeedSource(this).withAccountLists(descriptor) { section, request ->
        readCopyAccountList(
            sessionStore, httpClient, CopyHotApiSupport.HOTMANGA_API_HOSTS, section, request,
            "comics", CopyHotApiSupport::buildHotmangaHeaders,
        ) { CopyHotApiSupport.parseComicSummary(it, id, descriptor.baseUrl, WEB_COMIC_PREFIX) }
    }

    override val searchSource: SearchSource = relamanhuaSearchSource(this)

    override suspend fun workFeatures() = comicSeriesFeatures
    override val gallerySource: GallerySource = CopyHotGallerySource(
        CopyHotGallerySpec(
            siteId = SiteId.RELAMANHUA,
            label = "热辣漫画",
            descriptor = descriptor,
            chapterWebUrl = { pathWord, uuid -> "${descriptor.baseUrl}/v2h5/comicContent/$pathWord/$uuid" },
            comicWebUrl = { pathWord -> "${descriptor.baseUrl}${WEB_COMIC_PREFIX}/$pathWord" },
            fetchComicDetailResults = { pathWord -> fetchComicDetailResults(pathWord) },
            loadChapters = { pathWord, groups -> loadChapters(pathWord, groups) },
            loadChapterImages = { pathWord, uuid, forceReload ->
                loadChapterImages(pathWord, uuid, forceReload)
            },
            fetchComments = { uuid -> CopyCommentFeed.COMIC.load(id, uuid, 0) { path, query -> api(path, query) } },
            extractPathWord = { url -> extractPathWord(url) },
            parseChapterUuid = { url -> parseChapterUuid(url) },
        ),
    )

    override val linkResolver: LinkResolver = relamanhuaLinkResolver(this)

    companion object {
        val SITE_ID: SiteId = SiteId.RELAMANHUA
        const val BASE_URL: String = "https://m.relamanhua.org"
        const val API_BASE: String = "https://mapi.hotmangasg.com/api/v3"
        internal const val WEB_COMIC_PREFIX = "/v2h5/details/comic"

        internal const val MAX_HOST_ATTEMPTS = 4
        private const val DETAIL_CACHE_TTL_MS = 5 * 60 * 1_000L
        private const val CHAPTER_CACHE_TTL_MS = 30 * 60 * 1_000L

        val DESCRIPTOR: SiteDescriptor = SiteDescriptor(
            id = SITE_ID,
            displayName = "热辣漫画",
            shortName = "热辣",
            primaryKind = MediaKind.SERIAL_COMIC,
            supportedKinds = setOf(MediaKind.SERIAL_COMIC),
            defaultHost = "m.relamanhua.org",
            mirrorHosts = listOf(
                "relamanhua.org",
                "www.relamanhua.org",
                "www.relamanhua.com",
                "relamanhua.com",
                "www.hotmangasd.com",
                "www.hotmangasg.com",
                "2024manga.com",
                "m.2024manga.com",
                "manga2026.xyz",
                "m.manga2026.xyz",
            ),
            accessNote = "多节点热辣 API 直出图页 JSON；支持可选账号登录",
            capabilities = setOf(
                SiteCapability.FEED,
                SiteCapability.EXPLORE,
                SiteCapability.SEARCH,
                SiteCapability.TAGS,
                SiteCapability.AUTHORS,
                SiteCapability.COMMENTS,
                SiteCapability.AUTH,
                SiteCapability.MIRRORS,
                SiteCapability.LISTING_TAGS,
            ),
            feedSorts = listOf(FeedSort.NEWEST, FeedSort.POPULAR),
            sections = CopyHotApiSupport.CATALOG_SECTIONS,
            searchScopes = listOf(SearchScope.ALL, SearchScope.TAG, SearchScope.AUTHOR),
            supportedFilters = setOf(AdvancedFilterField.CATEGORY),
            networkProfile = SiteNetworkProfile(
                userAgent = SiteNetworkProfile.DEFAULT_MOBILE_UA,
                referer = "$BASE_URL/",
                mediaReferer = "$BASE_URL/",
                apiBase = API_BASE,
                apiHosts = CopyHotApiSupport.HOTMANGA_API_HOSTS.toSet(),
                mediaDomains = setOf(
                    "mangafunb.fun",
                    "mangafuna.xyz",
                    "mangafunc.fun",
                    "hotmangasg.com",
                    "hotmangasd.com",
                    "hotmangasf.com",
                    "manga2026.xyz",
                    "copy4000.com",
                    "copy5000.com",
                    "copy3000.com",
                    "2026copy.com",
                ),
                pageIntervalMs = 500L,
                imageIntervalMs = 150L,
            ),
        )
    }
}
