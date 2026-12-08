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
import com.raven.app.core.model.VideoStream

/**
 * rou.video descriptor and shared regex constants.
 */
internal data class EvPlaybackInfo(
    val streams: List<VideoStream>,
    val thumbVttUrl: String?,
    val durationSeconds: Int? = null,
    val views: Long? = null,
    val dateLabel: String? = null,
    val posterUrl: String? = null,
)

internal object RouvideoModels {
    internal const val DEFAULT_COVER_RATIO: Float = 1280f / 800f

    internal val videoPathRegex = Regex("^/v/([A-Za-z0-9]{16,40})/?$")
    internal val seriesPathRegex = Regex("^/s/([A-Za-z0-9]{16,40})/?$")
    internal val seriesIdOnlyRegex = Regex("^[A-Za-z0-9]{16,40}$")
    internal val chineseDurationCheck = Regex("^(\\d+(?:小時|小时|時|时))?\\d+分\\d+秒$")
    internal val clockDurationCheck = Regex("^\\d+:\\d{2}(:\\d{2})?$")
    internal val pageParamRegex = Regex("[?&]page=(\\d+)")

    val DESCRIPTOR: SiteDescriptor = SiteDescriptor(
        id = SiteId.ROUVIDEO,
        displayName = "rou.video",
        shortName = "rou.video",
        primaryKind = MediaKind.VIDEO,
        defaultHost = "rou.video",
        capabilities = setOf(
            SiteCapability.FEED,
            SiteCapability.EXPLORE,
            SiteCapability.SEARCH,
            SiteCapability.ADVANCED_SEARCH,
            SiteCapability.DIRECTORY,
            SiteCapability.TAGS,
            SiteCapability.RELATED,
        ),
        feedSorts = listOf(FeedSort.NEWEST),
        sections = listOf(
            SiteSectionSpec("home", "为你推荐", "站点自己排的首页流", defaultSort = FeedSort.NEWEST),
            SiteSectionSpec("v", "全部影片", defaultSort = FeedSort.NEWEST),
            SiteSectionSpec("category", "探索分类", "按题材与片商浏览", isDirectory = true),
            SiteSectionSpec("series", "系列", isDirectory = true),
        ),
        searchScopes = listOf(SearchScope.ALL, SearchScope.TAG),
        supportedFilters = setOf(AdvancedFilterField.DURATION),
        networkProfile = SiteNetworkProfile(
            userAgent = SiteNetworkProfile.DEFAULT_MOBILE_UA,
            referer = "${RouvideoSitePlugin.BASE_URL}/",
            mediaReferer = "${RouvideoSitePlugin.BASE_URL}/",
            mediaDomains = setOf("rn221.xyz", "rn252.xyz"),
        ),
    )
}
