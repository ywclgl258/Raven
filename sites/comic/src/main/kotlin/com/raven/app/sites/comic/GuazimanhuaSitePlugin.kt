package com.raven.app.sites.comic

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
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.SeriesSource
import com.raven.app.core.sitespi.SitePlugin

/**
 * 瓜子漫画 (`SiteId.GUAZIMANHUA`) 连载漫画插件。
 *
 * 站点为服务端渲染的 PHP 站点：
 * - 列表页：`/update.php`、`/category.php`、搜索 `/search.php?q=`
 * - 详情页：`/comic.php?id=<comicId>`，包含 `<h1>` 标题、`application/ld+json` 章节目录
 * - 阅读页：`/chapter.php?id=<chapterId>`，所有图页 URL 直接内嵌在 HTML 中
 *
 * 本插件把「章节」映射为一个图库：详情页默认打开第一章，页数为该章节图页数量；
 * 章节列表通过 `section = "chapters"` 的 Feed 请求暴露。
 */
class GuazimanhuaSitePlugin(
    httpClient: HttpClientAdapter,
) : SitePlugin {

    private val parser = GuaziParser(DESCRIPTOR)
    private val api = GuaziApi(httpClient, DESCRIPTOR, parser)
    private val routing = GuaziRouting(DESCRIPTOR)
    private val feeds = GuaziFeedSource(api, parser, routing)
    private val gallery = GuaziGallerySource(DESCRIPTOR, api, parser, routing)

    override val descriptor: SiteDescriptor = DESCRIPTOR

    override val seriesSource: SeriesSource = feeds

    override val feedSource: FeedSource = feeds

    override val searchSource: SearchSource = feeds

    override suspend fun workFeatures() = comicSeriesFeatures
    override val gallerySource: GallerySource = gallery

    override val linkResolver: LinkResolver = GuaziLinkResolver(DESCRIPTOR, routing)

    companion object {
        val SITE_ID: SiteId = SiteId.GUAZIMANHUA
        const val BASE_URL: String = "https://www.guazimanhua.com"
        const val CHAPTERS_SECTION: String = "chapters"
        const val CHAPTERS_FRAGMENT: String = "chapters"

        internal val FEED_SORTS = listOf(
            FeedSort.NEWEST,
            FeedSort.POPULAR,
            FeedSort.TRENDING,
            FeedSort.RATING,
        )

        /**
         * 站点 `/category.php` 暴露的完整筛选维度（题材 / 地区 / 受众 / 连载状态）。
         * section id 编码为 `cid_<id>` / `city_<id>` / `aud_<id>` / `end_<id>`，
         * 由 `resolveFeedUrl` 还原为对应查询参数。
         */
        internal val SECTIONS: List<SiteSectionSpec> = buildList {
            add(SiteSectionSpec("latest", "最近更新", defaultSort = FeedSort.NEWEST))
            add(SiteSectionSpec("popular", "人气榜", defaultSort = FeedSort.POPULAR))
            addAll(guaziRankSections())
            fun dimension(group: String, vararg values: Pair<String, String>) {
                values.forEach { (id, title) ->
                    add(SiteSectionSpec(id, title, category = id, groupTitle = group))
                }
            }
            dimension(
                "题材",
                "cid_41" to "耽美", "cid_9" to "恋爱", "cid_29" to "校园", "cid_5" to "霸总",
                "cid_42" to "都市", "cid_8" to "穿越", "cid_23" to "古风", "cid_25" to "玄幻",
                "cid_31" to "奇幻", "cid_22" to "科幻", "cid_21" to "灵异", "cid_54" to "动作",
                "cid_11" to "悬疑", "cid_30" to "冒险", "cid_15" to "搞笑", "cid_13" to "热血",
                "cid_14" to "恐怖", "cid_148" to "系统", "cid_97" to "逆袭", "cid_55" to "脑洞",
                "cid_61" to "复仇", "cid_17" to "真人", "cid_27" to "其它",
            )
            dimension(
                "地区",
                "city_42" to "大陆", "city_43" to "欧美", "city_77" to "港台",
                "city_78" to "日韩", "city_338" to "国漫",
            )
            dimension("受众", "aud_1" to "男频", "aud_2" to "女频")
            dimension("连载状态", "end_2" to "连载中", "end_1" to "已完结")
        }

        val DESCRIPTOR: SiteDescriptor = SiteDescriptor(
            id = SITE_ID,
            displayName = "瓜子漫画",
            shortName = "瓜子",
            primaryKind = MediaKind.SERIAL_COMIC,
            supportedKinds = setOf(MediaKind.SERIAL_COMIC),
            defaultHost = "www.guazimanhua.com",
            accessNote = "连载国漫站点，详情页自动打开第一章",
            capabilities = setOf(
                SiteCapability.FEED,
                SiteCapability.EXPLORE,
                SiteCapability.SEARCH,
                SiteCapability.TAGS,
                SiteCapability.LISTING_TAGS,
                SiteCapability.AUTHORS,
                SiteCapability.RELATED,
            ),
            feedSorts = FEED_SORTS,
            sections = SECTIONS,
            searchScopes = listOf(SearchScope.ALL),
            networkProfile = SiteNetworkProfile(
                userAgent = SiteNetworkProfile.DESKTOP_WINDOWS_UA,
                referer = "$BASE_URL/",
                mediaReferer = "$BASE_URL/",
                mediaDomains = setOf("img.guazicdn.com"),
            ),
        )
    }
}
