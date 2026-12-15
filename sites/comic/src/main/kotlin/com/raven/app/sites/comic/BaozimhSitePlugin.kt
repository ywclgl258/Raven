package com.raven.app.sites.comic

import com.raven.app.core.model.AdvancedFilterField
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.GalleryPage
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
import com.raven.app.core.sitespi.MirrorLeaseRouter
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.SeriesSource
import com.raven.app.core.sitespi.SitePlugin
import kotlinx.serialization.json.Json

/**
 * 包子漫畫 (`SiteId.BAOZIMH`) 连载漫画插件。
 *
 * 参考 `copymanga-copy20/baozimanhuaplus` 与 `keiyoushi/baozimanhua` 协议实现：
 * - 主流浏览走 `/api/bzmhq/amp_comic_list` JSON API（`tw.webmota.com` 默认优先，免人机挑战）
 * - 多镜像节点租约路由 (`MirrorLeaseRouter`)；遇到 `x-gatekeeper-challenge` / Cloudflare 挑战
 *   自动切换健康镜像，全部被拦截时明确抛出 [SiteException.Forbidden] (`isChallenge = true`)
 * - 详情页兼容 `#chapter-items`、`#chapters_other_list` 与 `/user/page_direct` 链接规范化
 * - 章节图页自动跟随同章多页 (`div.next_chapter a`) 并支持 `CHAPTER_FALLBACK_HOSTS` 兜底最后一话 404
 * - 图床失败支持 `reloadUrlOnError` 在 `baozimh.com` / `baozicdn.com` / `bzcdn.net` 节点间切换自愈
 */
class BaozimhSitePlugin @JvmOverloads constructor(
    internal val httpClient: HttpClientAdapter,
    private val clockMs: () -> Long = System::currentTimeMillis,
) : SitePlugin {

    internal val json = Json { ignoreUnknownKeys = true; isLenient = true }

    internal val mirrorRouter = MirrorLeaseRouter(
        hosts = ALL_SITE_HOSTS,
        clockMs = clockMs,
    )

    internal val detailCache = LruCache<String, BaozimhParser.ParsedComicDetail>(
        maxEntries = 64,
        ttlMs = DETAIL_CACHE_TTL_MS,
        clockMs = clockMs,
    )
    internal val chapterImageCache = LruCache<String, List<GalleryPage>>(
        maxEntries = 128,
        ttlMs = CHAPTER_CACHE_TTL_MS,
        clockMs = clockMs,
    )

    override val descriptor: SiteDescriptor = DESCRIPTOR

    internal val parser = BaozimhParser(
        descriptor = descriptor,
        json = json,
        extractComicId = { url -> this.extractComicId(url) },
        parseChapterIdentity = { url -> this.parseChapterIdentity(url) },
    )

    override val hostRouter: HostRouter = mirrorRouter

    override val seriesSource: SeriesSource = baozimhSeriesSource(this)

    override val feedSource: FeedSource = baozimhFeedSource(this)

    override val searchSource: SearchSource = baozimhSearchSource(this)

    override val gallerySource: GallerySource = baozimhGallerySource(this)

    override val linkResolver: LinkResolver = baozimhLinkResolver(this)

    companion object {
        val SITE_ID: SiteId = SiteId.BAOZIMH
        const val BASE_URL: String = "https://tw.webmota.com"

        val ALL_SITE_HOSTS: List<String> = listOf(
            "tw.webmota.com",
            "www.twbzmg.com",
            "cn.webmota.com",
            "www.webmota.com",
            "tw.twmanga.com",
            "tw.kukuc.co",
            "tw.dinnerku.com",
            "www.baozimh.com",
            "cn.baozimh.com",
            "tw.baozimh.com",
        )

        internal val CHAPTER_FALLBACK_HOSTS: List<String> = listOf(
            "www.twbzmg.com",
            "app3.baozimh.com",
            "app4.baozimh.com",
        )

        internal val IMAGE_CDN_MODES: List<String> = listOf(
            "direct",
            "baozicdn",
            "baozimh",
            "s2.bzcdn.net",
            "s1.bzcdn.net",
        )

        internal const val PAGE_SIZE = 36
        internal const val MAX_MIRROR_ATTEMPTS = 4
        internal const val MAX_SUB_PAGES = 20
        private const val DETAIL_CACHE_TTL_MS = 5 * 60 * 1_000L
        private const val CHAPTER_CACHE_TTL_MS = 30 * 60 * 1_000L

        internal val TYPE_NAME_TO_SLUG: Map<String, String> = mapOf(
            "恋爱" to "lianai",
            "戀愛" to "lianai",
            "热血" to "rexue",
            "熱血" to "rexue",
            "奇幻" to "qihuan",
            "都市" to "dushi",
            "玄幻" to "xuanhuan",
            "古风" to "gufeng",
            "古風" to "gufeng",
            "悬疑" to "xuanyi",
            "懸疑" to "xuanyi",
            "搞笑" to "gaoxiao",
            "科幻" to "kehuan",
            "武侠" to "wuxia",
            "武俠" to "wuxia",
            "恐怖" to "kongbu",
            "耽美" to "danmei",
            "百合" to "baihe",
        )

        internal val SECTIONS: List<SiteSectionSpec> = listOf(
            SiteSectionSpec("popular", "热门漫画", defaultSort = FeedSort.POPULAR),
            SiteSectionSpec("new", "最新上架", defaultSort = FeedSort.NEWEST),
            SiteSectionSpec("ongoing", "连载中"),
            SiteSectionSpec("completed", "已完结"),
            SiteSectionSpec("region_cn", "国漫"),
            SiteSectionSpec("region_jp", "日漫"),
            SiteSectionSpec("region_kr", "韩漫"),
            SiteSectionSpec("region_en", "欧美"),
            SiteSectionSpec("type_lianai", "恋爱"),
            SiteSectionSpec("type_rexue", "热血"),
            SiteSectionSpec("type_qihuan", "奇幻"),
            SiteSectionSpec("type_dushi", "都市"),
            SiteSectionSpec("type_xuanhuan", "玄幻"),
            SiteSectionSpec("type_gufeng", "古风"),
            SiteSectionSpec("type_xuanyi", "悬疑"),
            SiteSectionSpec("type_gaoxiao", "搞笑"),
        )

        val DESCRIPTOR: SiteDescriptor = SiteDescriptor(
            id = SITE_ID,
            displayName = "包子漫畫",
            shortName = "包子",
            primaryKind = MediaKind.SERIAL_COMIC,
            supportedKinds = setOf(MediaKind.SERIAL_COMIC),
            defaultHost = "tw.webmota.com",
            mirrorHosts = ALL_SITE_HOSTS.drop(1) + listOf(
                "appcn.baozimh.com",
                "app3.baozimh.com",
                "app4.baozimh.com",
            ),
            accessNote = "默认使用 tw.webmota.com 免验证节点；支持多图床 CDN 故障自愈",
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
            feedSorts = listOf(FeedSort.POPULAR, FeedSort.NEWEST),
            sections = SECTIONS,
            searchScopes = listOf(SearchScope.ALL),
            supportedFilters = setOf(AdvancedFilterField.CATEGORY),
            networkProfile = SiteNetworkProfile(
                userAgent = SiteNetworkProfile.DEFAULT_MOBILE_UA,
                referer = "$BASE_URL/",
                mediaReferer = "$BASE_URL/",
                apiBase = BASE_URL,
                apiHosts = ALL_SITE_HOSTS.toSet(),
                mediaDomains = setOf(
                    "baozimh.com",
                    "baozicdn.com",
                    "bzcdn.net",
                    "webmota.com",
                    "twbzmg.com",
                    "twmanga.com",
                    "kukuc.co",
                ),
                pageIntervalMs = 500L,
                imageIntervalMs = 120L,
            ),
        )
    }
}
