package com.raven.app.sites.comic

import com.raven.app.core.model.AdvancedFilterField
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.GallerySource
import com.raven.app.core.sitespi.HostRouter
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.LruCache
import com.raven.app.core.sitespi.MediaTransportHook
import com.raven.app.core.sitespi.MirrorLeaseRouter
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.SeriesSource
import com.raven.app.core.sitespi.SitePlugin
import kotlinx.coroutines.sync.Mutex
import kotlinx.serialization.json.Json

/**
 * 漫蛙2 (`SiteId.MANWA2`) 连载漫画插件。
 *
 * 参考 `copymanga-copy20/manwayuplus` 与 `keiyoushi/manwa` 协议实现：
 * - 自动跟踪主域名跳转（如 `manwari.cc` -> `manwauu.cc`），避免 `POST /api/cate` 在 302 时退化为 GET 405
 * - 支持 `POST /api/cate`、HTML 卡片降级解析、`GET /api/search`、`GET /api/comic/{id}`、
 *   `GET /api/comic/{id}/chapters`、`GET /api/comic/image/{chapterId}`
 * - 暴露 [ManwaImageAesProtocol] [MediaTransportHook]，通过 `:core:network` 与 `:core:media`
 *   透明解密封面与章节加密图片，并在图床失败时自动切换多条 CDN 线路 + 刷新 `/static/assets/js/base.js` 中的 `AES_KEY`
 */
class Manwa2SitePlugin @JvmOverloads constructor(
    internal val httpClient: HttpClientAdapter,
    internal val clockMs: () -> Long = System::currentTimeMillis,
) : SitePlugin {

    internal val json = Json { ignoreUnknownKeys = true; isLenient = true }
    internal val hostResolveMutex = Mutex()
    internal val keyRefreshMutex = Mutex()

    @Volatile
    internal var currentAesKey: String = ManwaImageAesProtocol.DEFAULT_AES_KEY

    @Volatile
    internal var lastKeyRefreshAtMs: Long = 0L

    internal data class ResolvedHost(
        val host: String,
        val routeKey: String,
        val mirrors: List<String>,
        val expiresAtMs: Long,
    )

    @Volatile internal var resolvedHost: ResolvedHost? = null

    internal val mirrorRouter = MirrorLeaseRouter(
        hosts = ALL_SITE_HOSTS,
        clockMs = clockMs,
    )

    internal val detailCache = LruCache<String, Manwa2Parser.ComicMeta>(
        maxEntries = 64,
        ttlMs = DETAIL_CACHE_TTL_MS,
        clockMs = clockMs,
    )
    internal val chapterListCache = LruCache<String, List<Manwa2Parser.ChapterEntry>>(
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

    internal val parser = Manwa2Parser(
        descriptor = descriptor,
        extractComicId = ::extractComicId,
        rewriteImageHost = ::rewriteImageHost,
    )

    override val hostRouter: HostRouter = mirrorRouter

    override val seriesSource: SeriesSource = manwa2SeriesSource(this)

    override val mediaTransportHook: MediaTransportHook =
        ManwaImageAesProtocol.createTransportHook(
            keyProvider = { currentAesKey },
            urlMatcher = ::isEncryptedImageUrl,
        )

    override val feedSource: FeedSource = manwa2FeedSource(this)
    override val searchSource: SearchSource = manwa2SearchSource(this)
    override suspend fun workFeatures() = stripSeriesFeatures
    override val gallerySource: GallerySource = manwa2GallerySource(this)
    override val linkResolver: LinkResolver = manwa2LinkResolver(this)

    internal fun extractComicId(url: String): String? {
        val parsed = ComicUrl.parse(url) ?: return null
        val segments = parsed.pathSegments
        val idx = segments.indexOf("comic")
        if (idx >= 0) {
            return segments.getOrNull(idx + 1)?.takeIf { it.isNotBlank() && it != "image" }
        }
        val bookIdx = segments.indexOf("book")
        if (bookIdx >= 0) {
            return segments.getOrNull(bookIdx + 1)?.takeIf { it.isNotBlank() }
        }
        return null
    }

    internal fun rewriteImageHost(rawUrl: String, cdnIndex: Int): String {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return ""
        val targetCdn = CDN_HOSTS[cdnIndex.coerceIn(0, CDN_HOSTS.lastIndex)]
        if (trimmed.startsWith("/")) {
            return "https://$targetCdn$trimmed"
        }
        val parsed = ComicUrl.parse(trimmed) ?: return ""
        // Strip raw IP:port or stale CDN hosts (e.g., 52.128.238.250:5367, tu.mhttu.cc) onto active CDN host.
        return "https://$targetCdn${parsed.encodedPath}${parsed.rawQuery?.let { "?$it" }.orEmpty()}"
    }

    internal fun isEncryptedImageUrl(url: String): Boolean {
        val parsed = ComicUrl.parse(url) ?: return false
        val host = parsed.host
        return url.contains("/en_images/", ignoreCase = true) ||
            url.contains("v=20220724", ignoreCase = true) ||
            CDN_HOSTS.any { it.equals(host, ignoreCase = true) } ||
            descriptor.matchesMediaHost(host)
    }

    companion object {
        val SITE_ID: SiteId = SiteId.MANWA2
        const val BASE_URL: String = "https://manwauu.cc"

        val ALL_SITE_HOSTS: List<String> = listOf(
            "manwauu.cc",
            "www.mwli.cc",
            "mwli.cc",
            "www.manwack.cc",
            "www.manwacx.cc",
            "www.manwacs.cc",
            "manwari.cc",
            "manwaan.cc",
            "manwaye.cc",
            "manware.cc",
            "manwaqi.cc",
            "manwana.cc",
            "manwali.cc",
        )

        val CDN_HOSTS: List<String> = listOf(
            "tu.mwzu.cc",
            "svip.mwtt.cc",
            "fm.mwtt.cc",
            "mg.mwre.cc",
        )

        internal const val PAGE_SIZE = 20
        internal const val SEARCH_PAGE_SIZE = 20
        internal const val IMAGE_PAGE_SIZE = 9999
        internal const val MAX_IMAGE_PAGES = 10
        internal const val MAX_EMPTY_PAGE_RETRIES = 2
        internal const val DETAIL_CACHE_TTL_MS = 5 * 60 * 1_000L
        internal const val CHAPTER_CACHE_TTL_MS = 30 * 60 * 1_000L
        internal const val KEY_REFRESH_COOLDOWN_MS = 10 * 60 * 1_000L

        internal val SECTIONS: List<SiteSectionSpec> = listOf(
            SiteSectionSpec("latest", "最近更新", defaultSort = FeedSort.NEWEST),
            SiteSectionSpec("popular", "人气榜单", defaultSort = FeedSort.POPULAR),
            SiteSectionSpec("ongoing", "连载中"),
            SiteSectionSpec("completed", "已完结"),
            SiteSectionSpec("area_kr", "韩漫"),
            SiteSectionSpec("area_jp", "日漫"),
            SiteSectionSpec("area_cn", "国漫"),
        )

        val DESCRIPTOR: SiteDescriptor = SiteDescriptor(
            id = SITE_ID,
            displayName = "漫蛙2",
            shortName = "漫蛙2",
            primaryKind = MediaKind.SERIAL_COMIC,
            supportedKinds = setOf(MediaKind.SERIAL_COMIC),
            defaultHost = "manwauu.cc",
            mirrorHosts = (ALL_SITE_HOSTS.drop(1) + ALL_SITE_HOSTS.filterNot { it.startsWith("www.") }.map { "www.$it" }).distinct(),
            accessNote = "支持多镜像自动跳转、多图源 CDN 自愈及 AES-CBC 图片透明解密",
            capabilities = setOf(
                SiteCapability.FEED,
                SiteCapability.EXPLORE,
                SiteCapability.SEARCH,
                SiteCapability.TAGS,
                SiteCapability.AUTHORS,
                SiteCapability.RELATED,
                SiteCapability.MIRRORS,
                SiteCapability.LISTING_TAGS,
            ),
            feedSorts = listOf(FeedSort.NEWEST, FeedSort.POPULAR),
            sections = SECTIONS,
            searchScopes = listOf(SearchScope.ALL, SearchScope.TAG),
            supportedFilters = setOf(AdvancedFilterField.INCLUDE_TAGS, AdvancedFilterField.CATEGORY),
            networkProfile = SiteNetworkProfile(
                userAgent = SiteNetworkProfile.DEFAULT_MOBILE_UA,
                referer = "$BASE_URL/",
                mediaReferer = "$BASE_URL/",
                apiBase = BASE_URL,
                apiHosts = ALL_SITE_HOSTS.toSet(),
                mediaDomains = setOf(
                    "mwzu.cc",
                    "mwtt.cc",
                    "mwre.cc",
                    "mhttu.cc",
                    "mwtusi.cc",
                    "mwli.cc",
                    "manwack.cc",
                    "manwauu.cc",
                    "manwari.cc",
                    "manwaan.cc",
                ),
                pageIntervalMs = 450L,
                imageIntervalMs = 120L,
            ),
        )
    }
}
