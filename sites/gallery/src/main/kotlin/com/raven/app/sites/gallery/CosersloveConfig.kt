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

private val COSERSLOVE_SECTIONS = listOf(
    SiteSectionSpec(id = COSERSLOVE_LATEST_SECTION, title = "最新图集"),
    SiteSectionSpec(
        id = COSERSLOVE_VIDEO_SECTION,
        title = "含视频",
        subtitle = "带视频的图集",
        category = "videos",
    ),
)

/** CosersLove is registered as a photo site; video works link back to their album. */
internal fun buildCosersloveDescriptor(): SiteDescriptor = SiteDescriptor(
    id = SiteId.COSERSLOVE,
    displayName = "CosersLove",
    shortName = "Coser",
    primaryKind = MediaKind.PHOTO,
    defaultHost = COSERSLOVE_HOST,
    capabilities = setOf(
        SiteCapability.FEED,
        SiteCapability.SEARCH,
        SiteCapability.ORIGINAL_IMAGES,
        SiteCapability.CHALLENGE_VERIFICATION,
    ),
    searchScopes = listOf(SearchScope.ALL),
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
