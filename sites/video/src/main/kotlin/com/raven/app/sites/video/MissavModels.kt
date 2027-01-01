package com.raven.app.sites.video

import com.raven.app.core.model.AdvancedFilterField
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.model.SiteSectionSpec

/**
 * MissAV descriptor and shared URL-shape constants.
 */
internal object MissavModels {
    internal val videoPathRegex = Regex("^/([a-z0-9]+(?:[-_][a-z0-9]+)+)/?$", RegexOption.IGNORE_CASE)
    internal val langPrefixRegex = Regex("^[a-z]{2}(?:-[a-z]{2})?$", RegexOption.IGNORE_CASE)
    internal val mirrorSegmentRegex = Regex("^dm\\d+$", RegexOption.IGNORE_CASE)
    internal val NON_VIDEO_ROOT_SEGMENTS: Set<String> = setOf(
        "search", "genres", "actresses", "new", "release",
        "uncensored-leak", "chinese-subtitle", "makers",
        "today-hot", "weekly-hot", "monthly-hot",
        "series", "labels", "tags",
    )

    val DESCRIPTOR: SiteDescriptor = SiteDescriptor(
        id = SiteId.MISSAV,
        displayName = "MissAV",
        shortName = "MissAV",
        primaryKind = MediaKind.VIDEO,
        defaultHost = "missav.ws",
        mirrorHosts = listOf("missav.media", "missav.live", "missav123.com"),
        capabilities = setOf(
            SiteCapability.FEED,
            SiteCapability.EXPLORE,
            SiteCapability.SEARCH,
            SiteCapability.ADVANCED_SEARCH,
            SiteCapability.DIRECTORY,
            SiteCapability.TAGS,
            SiteCapability.AUTHORS,
            SiteCapability.RELATED,
            SiteCapability.MIRRORS,
            SiteCapability.STREAM_QUALITIES,
        ),
        accessNote = "受限时切换镜像",
        feedSorts = listOf(
            FeedSort.NEWEST, FeedSort.VIEWS, FeedSort.VIEWS_TODAY, FeedSort.VIEWS_WEEK,
            FeedSort.VIEWS_MONTH, FeedSort.LIKES, FeedSort.POPULAR,
        ),
        sections = listOf(
            SiteSectionSpec("new", "最近更新", "刚上架的作品", defaultSort = FeedSort.NEWEST),
            SiteSectionSpec("release", "新作上市", defaultSort = FeedSort.NEWEST),
            SiteSectionSpec("today-hot", "今日热门", defaultSort = FeedSort.POPULAR),
            SiteSectionSpec("weekly-hot", "本周热门", defaultSort = FeedSort.POPULAR),
            SiteSectionSpec("monthly-hot", "本月热门", defaultSort = FeedSort.POPULAR),
            SiteSectionSpec("uncensored-leak", "无码流出", category = "uncensored-leak"),
            SiteSectionSpec("chinese-subtitle", "中文字幕", category = "chinese-subtitle"),
            SiteSectionSpec("popular", "人气排行", defaultSort = FeedSort.POPULAR),
            SiteSectionSpec("genres", "类型索引", "按题材浏览", isDirectory = true),
            SiteSectionSpec("actresses", "女优列表", isDirectory = true),
            SiteSectionSpec("makers", "片商列表", isDirectory = true),
        ),
        searchScopes = listOf(SearchScope.ALL, SearchScope.TAG, SearchScope.AUTHOR),
        supportedFilters = setOf(AdvancedFilterField.DURATION),
        networkProfile = SiteNetworkProfile(
            userAgent = SiteNetworkProfile.DEFAULT_MOBILE_UA,
            referer = "${MissavSitePlugin.BASE_URL}/",
            mediaReferer = "${MissavSitePlugin.BASE_URL}/",
            mediaDomains = setOf("mrstcdn.store", "surrit.com"),
        ),
        featuredSectionIds = listOf("new", "today-hot", "genres", "actresses", "makers"),
    )
}
