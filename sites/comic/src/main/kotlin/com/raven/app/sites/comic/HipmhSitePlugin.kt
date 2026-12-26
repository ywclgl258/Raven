package com.raven.app.sites.comic

import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.sitespi.DirectorySource
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.GallerySource
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.LruCache
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.SeriesSource
import com.raven.app.core.sitespi.SitePlugin
import kotlinx.serialization.json.Json

/**
 * 嬉皮漫畫 (`SiteId.HIPMH`) 连载漫画插件。
 *
 * 对齐 `copymanga-copy20/hipmh-v1.6.1` 协议：
 * - 列表：`GET https://hipapi1.s3file.top/v1/mangas`（更新、人气、排行、完结/连载、分类与题材）
 * - 搜索：优先走专用接口 `GET /v1/search?q=<q>&page=<p>&page_size=20`，异常时平滑降级 `/v1/mangas?keyword=`
 * - 章节目录：支持全分页拉取（不再截断于 200 话），优先使用作品页 `#chapters-config[data-mid]`
 * - 作品详情：完整解析作者、标签、简介、别名与连载状态
 * - 章节阅读：`GET /v2/chapter?hid=<apiHid>`，严格校验 `qM9`/`Vx`/`pL0`/`Z7` 混淆编码及诱饵页剔除，
 *   配合 `LruCache` 缓存与双线图床（`tx` <-> `cf`）`reloadUrlOnError` 自动切换自愈
 */
class HipmhSitePlugin @JvmOverloads constructor(
    internal val httpClient: HttpClientAdapter,
    clockMs: () -> Long = System::currentTimeMillis,
) : SitePlugin {

    internal val json = Json { ignoreUnknownKeys = true; isLenient = true }

    internal val chapterCache = LruCache<String, ChapterData>(
        maxEntries = 128,
        ttlMs = CHAPTER_CACHE_TTL_MS,
        clockMs = clockMs,
    )

    override val descriptor: SiteDescriptor = DESCRIPTOR

    internal val parser = HipmhParser(descriptor, json)

    private val feeds = HipmhFeedSource(this)
    private val gallery = HipmhGallerySource(this)

    override val seriesSource: SeriesSource = feeds

    override val feedSource: FeedSource = feeds
    override val directorySource: DirectorySource = feeds

    override val searchSource: SearchSource = feeds

    override suspend fun workFeatures() = stripSeriesFeatures
    override val gallerySource: GallerySource = gallery

    override val linkResolver: LinkResolver = HipmhLinkResolver(this)

    companion object {
        val SITE_ID: SiteId = SiteId.HIPMH
        const val BASE_URL: String = "https://m.hipmh.com"
        const val READER_BASE: String = "https://reader.hipmh.top"
        const val API_BASE: String = "https://hipapi1.s3file.top"
        const val COVER_BASE: String = "https://cover.s3imgs.top"
        internal const val PAGE_SIZE = 18
        internal const val SEARCH_PAGE_SIZE = 20
        internal const val CHAPTER_PAGE_SIZE = 100
        internal const val MAX_CHAPTER_PAGES = 40
        private const val CHAPTER_CACHE_TTL_MS = 30 * 60 * 1_000L

        /** Sorts the unfiltered `/v1/mangas` list entry actually forwards to the request. */
        internal val SORT_OVERRIDABLE_SORTS: List<FeedSort> = listOf(
            FeedSort.NEWEST,
            FeedSort.POPULAR,
        )

        internal val SECTIONS: List<SiteSectionSpec> = listOf(
            SiteSectionSpec("latest", "最近更新", defaultSort = FeedSort.NEWEST),
            SiteSectionSpec("popular", "人氣", defaultSort = FeedSort.POPULAR),
            SiteSectionSpec("random", "隨機漫畫"),
            SiteSectionSpec("explore", "探索題材與標籤", isDirectory = true),
            SiteSectionSpec("new", "最新上架", defaultSort = FeedSort.NEWEST),
            SiteSectionSpec("ongoing", "連載中"),
            SiteSectionSpec("completed", "已完結"),
            SiteSectionSpec("cat_cn", "國漫"),
            SiteSectionSpec("cat_ko", "韓漫"),
            SiteSectionSpec("genre_wu-xia", "武俠"),
            SiteSectionSpec("genre_xi-tong", "系統"),
            SiteSectionSpec("genre_mao-xian", "冒險"),
            SiteSectionSpec("genre_yi-neng", "異能"),
            SiteSectionSpec("genre_ju-qing", "劇情"),
            SiteSectionSpec("genre_gong-dou", "宮鬥"),
            SiteSectionSpec("genre_ni-xi", "逆襲"),
        )

        internal val GENRE_IDS: Map<String, Int> = mapOf(
            "genre_wu-xia" to 39,
            "genre_xi-tong" to 67,
            "genre_mao-xian" to 38,
            "genre_yi-neng" to 51,
            "genre_ju-qing" to 3,
            "genre_gong-dou" to 44,
            "genre_ni-xi" to 32,
        )

        val DESCRIPTOR: SiteDescriptor = SiteDescriptor(
            id = SITE_ID,
            displayName = "嬉皮漫畫",
            shortName = "嬉皮",
            primaryKind = MediaKind.SERIAL_COMIC,
            supportedKinds = setOf(MediaKind.SERIAL_COMIC),
            defaultHost = "m.hipmh.com",
            mirrorHosts = listOf("hipmh.com", "www.hipmh.com", "reader.hipmh.top"),
            accessNote = "支持 /v1/search 专用搜索、全分页章节与双线路图床自愈",
            capabilities = setOf(
                SiteCapability.FEED,
                SiteCapability.EXPLORE,
                SiteCapability.DIRECTORY,
                SiteCapability.SEARCH,
                SiteCapability.TAGS,
                SiteCapability.AUTHORS,
                SiteCapability.RELATED,
                SiteCapability.LISTING_TAGS,
            ),
            feedSorts = listOf(FeedSort.NEWEST, FeedSort.POPULAR),
            sections = SECTIONS,
            searchScopes = listOf(SearchScope.ALL),
            networkProfile = SiteNetworkProfile(
                userAgent = SiteNetworkProfile.DEFAULT_MOBILE_UA,
                referer = "$BASE_URL/",
                mediaReferer = "$READER_BASE/",
                apiBase = API_BASE,
                apiHosts = setOf("hipapi1.s3file.top"),
                mediaDomains = setOf("hipmh.com", "hipmh.top", "s3imgs.top", "s3file.top"),
                pageIntervalMs = 400L,
                imageIntervalMs = 120L,
            ),
        )
    }
}
