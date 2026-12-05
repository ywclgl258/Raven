package com.raven.app.sites.gallery

import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.model.SiteSectionSpec

internal object CosersloveSections {
    const val LATEST = "latest"
    const val WITH_VIDEO = "with-video"
    const val CATEGORY = "category"
    const val TAG = "tag"
    const val COSER = "coser"

    const val DIR_COSERS = "cosers"
    const val DIR_CATEGORIES = "categories"
    const val DIR_TAGS = "tags"

    val FILTER_SECTIONS = setOf(CATEGORY, TAG, COSER)
    val DIRECTORY_SECTION_IDS = setOf(DIR_COSERS, DIR_CATEGORIES, DIR_TAGS)

    val LATEST_SECTION = SiteSectionSpec(LATEST, "最新图集", mediaKind = MediaKind.PHOTO)
    val WITH_VIDEO_SECTION = SiteSectionSpec(
        WITH_VIDEO,
        "含视频图集",
        subtitle = "带短视频的写真合集",
        mediaKind = MediaKind.PHOTO,
    )
    val DIRECTORY_SECTIONS = listOf(
        SiteSectionSpec(DIR_COSERS, "Coser 目录", subtitle = "按出镜 Coser 浏览", mediaKind = MediaKind.PHOTO, isDirectory = true),
        SiteSectionSpec(DIR_CATEGORIES, "分类目录", subtitle = "按作品与角色分类浏览", mediaKind = MediaKind.PHOTO, isDirectory = true),
        SiteSectionSpec(DIR_TAGS, "标签目录", subtitle = "按主题标签浏览", mediaKind = MediaKind.PHOTO, isDirectory = true),
    )

    val DESCRIPTOR = SiteDescriptor(
        id = SiteId.COSERSLOVE,
        displayName = "Cosers爱",
        shortName = "CosersLove",
        primaryKind = MediaKind.PHOTO,
        defaultHost = CosersloveSite.HOST,
        capabilities = setOf(
            SiteCapability.FEED,
            SiteCapability.EXPLORE,
            SiteCapability.SEARCH,
            SiteCapability.DIRECTORY,
            SiteCapability.TAGS,
            SiteCapability.AUTHORS,
            SiteCapability.RELATED,
            SiteCapability.ORIGINAL_IMAGES,
            SiteCapability.CHALLENGE_VERIFICATION,
        ),
        accessNote = "部分页面与高清图片受 Cloudflare 安全验证保护，遇到验证提示时点击「打开安全验证」手动完成即可。",
        sections = listOf(LATEST_SECTION, WITH_VIDEO_SECTION) + DIRECTORY_SECTIONS,
        searchScopes = listOf(SearchScope.ALL, SearchScope.TAG, SearchScope.AUTHOR),
        networkProfile = SiteNetworkProfile(
            userAgent = SiteNetworkProfile.DEFAULT_MOBILE_UA,
            referer = "${CosersloveSite.ORIGIN}/",
            mediaReferer = "${CosersloveSite.ORIGIN}/",
            mediaDomains = setOf(CosersloveSite.MEDIA_HOST),
            pageIntervalMs = 600L,
            imageIntervalMs = 150L,
            useBrowserChallengeHtml = true,
        ),
    )
}
