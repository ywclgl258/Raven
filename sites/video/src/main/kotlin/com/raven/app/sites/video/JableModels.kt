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
 * Jable descriptor and shared path/search regex constants.
 */
internal object JableModels {
    internal val playPathRegex = Regex("^/vodplay/(\\d+)-\\d+-\\d+/?$")
    internal val vodSearchSegmentRegex = Regex("^(.*?)-(time|hits)(-*)?(\\d+)?-*$")
    internal val vodTypeRegex = Regex("/vodtype/(\\d+)/?")
    internal val pagePathRegex = Regex("/page/(\\d+)/?")

    val DESCRIPTOR: SiteDescriptor = SiteDescriptor(
        id = SiteId.JABLE,
        displayName = "Jable",
        shortName = "Jable",
        primaryKind = MediaKind.VIDEO,
        supportedKinds = setOf(MediaKind.VIDEO),
        defaultHost = "jable.vip",
        mirrorHosts = listOf("jable.tv"),
        capabilities = setOf(
            SiteCapability.FEED,
            SiteCapability.EXPLORE,
            SiteCapability.SEARCH,
            SiteCapability.ADVANCED_SEARCH,
            SiteCapability.TAGS,
            SiteCapability.RELATED,
        ),
        feedSorts = listOf(FeedSort.NEWEST, FeedSort.POPULAR),
        sections = listOf(
            SiteSectionSpec("new", "最近更新", "刚上线的作品", defaultSort = FeedSort.NEWEST),
            SiteSectionSpec("hot", "最高人气", defaultSort = FeedSort.POPULAR),
            SiteSectionSpec("c28", "中文字幕", category = "28"),
            SiteSectionSpec("c21", "日本有码", category = "21"),
            SiteSectionSpec("c22", "日本无码", category = "22"),
            SiteSectionSpec("c20", "国产", category = "20"),
            SiteSectionSpec("c23", "欧美", category = "23"),
            SiteSectionSpec("c24", "动漫", category = "24"),
        ),
        searchScopes = listOf(SearchScope.ALL, SearchScope.TAG),
        supportedFilters = setOf(AdvancedFilterField.DURATION),
        networkProfile = SiteNetworkProfile(
            userAgent = SiteNetworkProfile.DEFAULT_MOBILE_UA,
            referer = "${JableSitePlugin.BASE_URL}/",
            mediaReferer = "${JableSitePlugin.BASE_URL}/",
            mediaDomains = setOf("senlin2026.com", "sl260204.top"),
        ),
    )
}
