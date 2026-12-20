package com.raven.app.sites.video

import com.raven.app.core.model.AdvancedFilterField
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteAccountList
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.model.accountSection

/**
 * Rule34Video descriptor and shared regex constants.
 */
internal object R34vModels {
    internal val videoIdRegex = Regex("/video/(\\d+)/?")

    val DESCRIPTOR: SiteDescriptor = SiteDescriptor(
        id = SiteId.R34V,
        displayName = "Rule34Video",
        shortName = "R34V",
        primaryKind = MediaKind.VIDEO,
        supportedKinds = setOf(MediaKind.VIDEO),
        defaultHost = "rule34video.com",
        capabilities = setOf(
            SiteCapability.FEED,
            SiteCapability.EXPLORE,
            SiteCapability.SEARCH,
            SiteCapability.ADVANCED_SEARCH,
            SiteCapability.DIRECTORY,
            SiteCapability.TAGS,
            SiteCapability.AUTHORS,
            SiteCapability.CHARACTERS,
            SiteCapability.COMMENTS,
            SiteCapability.RELATED,
            SiteCapability.AUTH,
            SiteCapability.STREAM_QUALITIES,
            SiteCapability.NATIVE_VIDEO_DOWNLOADS,
        ),
        feedSorts = listOf(
            FeedSort.RELEVANCE,
            FeedSort.NEWEST,
            FeedSort.VIEWS,
            FeedSort.VIEWS_TODAY,
            FeedSort.VIEWS_WEEK,
            FeedSort.VIEWS_MONTH,
            FeedSort.LIKES,
            FeedSort.RATING,
            FeedSort.DURATION,
            FeedSort.RANDOM,
        ),
        sections = listOf(
            SiteSectionSpec("popular", "本周热门", "最近一周最多播放", defaultSort = FeedSort.VIEWS_WEEK),
            SiteSectionSpec("latest", "最新更新", defaultSort = FeedSort.NEWEST),
            SiteSectionSpec("rated", "高分榜", defaultSort = FeedSort.RATING),
            SiteSectionSpec("foryou", "为你推荐", defaultSort = FeedSort.DEFAULT),
            accountSection("favorites", "原站收藏", SiteAccountList.FAVORITES),
            accountSection("watch-later", "稍后再看", SiteAccountList.WATCH_LATER),
            SiteSectionSpec("categories", "分类", "按内容类型浏览", isDirectory = true),
            SiteSectionSpec("works", "角色与作品", isDirectory = true),
            SiteSectionSpec("artists", "作者字母索引", "按原站 A–Z 顺序浏览", isDirectory = true),
            SiteSectionSpec("models", "作者索引", isDirectory = true),
            SiteSectionSpec("tags", "标签索引", isDirectory = true),
            SiteSectionSpec("channels", "频道索引", isDirectory = true),
        ),
        searchScopes = listOf(
            SearchScope.ALL,
            SearchScope.TAG,
            SearchScope.AUTHOR,
            SearchScope.CHARACTER,
        ),
        supportedFilters = setOf(
            AdvancedFilterField.INCLUDE_TAGS,
            AdvancedFilterField.DURATION,
            AdvancedFilterField.RATING,
        ),
        networkProfile = SiteNetworkProfile(
            userAgent = SiteNetworkProfile.DEFAULT_MOBILE_UA,
            referer = "${R34vSitePlugin.BASE_URL}/",
            mediaReferer = "${R34vSitePlugin.BASE_URL}/",
            mediaDomains = setOf("rule34video.com"),
            pageIntervalMs = 1_200L,
            imageIntervalMs = 350L,
        ),
        featuredSectionIds = listOf("popular", "latest", "works", "artists", "tags"),
    )
}
