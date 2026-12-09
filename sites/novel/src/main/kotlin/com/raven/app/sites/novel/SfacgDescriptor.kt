package com.raven.app.sites.novel

import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.model.SiteSectionSpec

/**
 * SF轻小说 (SiteId.SFACG) descriptor.
 *
 * The listing, detail, catalog and chapter pages are plain server-rendered HTML and the site's own
 * search endpoint answers without captcha or login, so this is the novel channel that supports
 * full-text search out of the box.
 */
internal object SfacgDescriptor {
    const val BASE_URL: String = "https://book.sfacg.com"
    const val SEARCH_URL: String = "https://s.sfacg.com"
    const val HOST: String = "book.sfacg.com"

    const val LIST_PAGE_PATH: String = "/List/default.aspx"
    const val RANK_PATH: String = "/rank/"

    val SECTIONS: List<SiteSectionSpec> = listOf(
        SiteSectionSpec(
            id = "latest",
            title = "最新作品",
            subtitle = "全站最新入库的轻小说",
            defaultSort = FeedSort.NEWEST,
            mediaKind = MediaKind.NOVEL,
        ),
        SiteSectionSpec(
            id = "rank",
            title = "月票榜",
            subtitle = "本月月票排行",
            defaultSort = FeedSort.POPULAR,
            mediaKind = MediaKind.NOVEL,
        ),
    )

    val descriptor: SiteDescriptor = SiteDescriptor(
        id = SiteId.SFACG,
        displayName = "SF轻小说",
        shortName = "SF轻小说",
        primaryKind = MediaKind.NOVEL,
        supportedKinds = setOf(MediaKind.NOVEL),
        defaultHost = HOST,
        mirrorHosts = listOf("www.sfacg.com", "s.sfacg.com"),
        capabilities = setOf(
            SiteCapability.FEED,
            SiteCapability.EXPLORE,
            SiteCapability.SEARCH,
        ),
        accessNote = "免登录阅读免费章节；VIP 章节需在原站购买后阅读",
        feedSorts = listOf(FeedSort.NEWEST, FeedSort.POPULAR),
        sections = SECTIONS,
        featuredSectionIds = listOf("latest"),
        searchScopes = listOf(SearchScope.ALL),
        networkProfile = SiteNetworkProfile(
            userAgent = SiteNetworkProfile.DESKTOP_WINDOWS_UA,
            referer = BASE_URL + "/",
            mediaReferer = BASE_URL + "/",
            mediaDomains = setOf("sfacg.com", "rs.sfacg.com"),
            pageIntervalMs = 350L,
            imageIntervalMs = 150L,
        ),
    )

    fun novelUrl(novelId: String): String = BASE_URL + "/Novel/" + novelId + "/"

    fun catalogUrl(novelId: String): String = BASE_URL + "/Novel/" + novelId + "/MainIndex/"
}
