package com.raven.app.sites.gallery

import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.model.SiteSectionSpec

internal const val COSERSLOVE_HOST = "coserslove.com"
internal const val COSERSLOVE_BASE_URL = "https://coserslove.com"
internal const val COSERSLOVE_MEDIA_HOST = "img.coserslove.com"
internal const val COSERSLOVE_VIDEOS_SITEMAP_URL = "https://coserslove.com/sitemaps/videos.xml"
internal const val COSERSLOVE_LATEST_SECTION = "latest"
internal const val COSERSLOVE_VIDEO_SECTION = "videos"
internal const val COSERSLOVE_COSER_SECTION = "coser"

private val COSERSLOVE_SECTIONS = listOf(
    SiteSectionSpec(id = COSERSLOVE_LATEST_SECTION, title = "最新图集"),
    SiteSectionSpec(
        id = COSERSLOVE_VIDEO_SECTION,
        title = "视频",
        subtitle = "清单连接失败时显示含视频图集",
        category = COSERSLOVE_VIDEO_SECTION,
        mediaKind = MediaKind.VIDEO,
        fallbackMediaKind = MediaKind.PHOTO,
    ),
)

internal fun buildCosersloveDescriptor(): SiteDescriptor = SiteDescriptor(
    id = SiteId.RETIRED_COSERSLOVE,
    displayName = "CosersLove",
    shortName = "Coser",
    primaryKind = MediaKind.PHOTO,
    supportedKinds = setOf(MediaKind.PHOTO, MediaKind.VIDEO),
    defaultHost = COSERSLOVE_HOST,
    capabilities = setOf(
        SiteCapability.FEED,
        SiteCapability.DUAL_MEDIA,
        SiteCapability.SEARCH,
        SiteCapability.RELATED,
        SiteCapability.ORIGINAL_IMAGES,
        SiteCapability.CHALLENGE_VERIFICATION,
    ),
    searchScopes = listOf(SearchScope.ALL, SearchScope.AUTHOR),
    accessNote = "图集详情受 Cloudflare 安全验证保护，遇到验证时会自动打开官方验证页。",
    sections = COSERSLOVE_SECTIONS,
    networkProfile = SiteNetworkProfile(
        mediaDomains = setOf(COSERSLOVE_MEDIA_HOST),
        pageIntervalMs = 500L,
        imageIntervalMs = 40L,
        useBrowserChallengeHtml = true,
        useBrowserChallengeApi = true,
    ),
)
