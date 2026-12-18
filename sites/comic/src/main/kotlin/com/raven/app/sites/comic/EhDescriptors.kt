package com.raven.app.sites.comic

import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteAccountList
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.model.accountSection

/**
 * Descriptor/section construction for the E-Hentai/ExHentai engine, split out of
 * [EhSharedEngine]'s companion so the engine file stays within the line budget.
 */

internal fun ehBuildSections(): List<SiteSectionSpec> = buildList {
    // Native site surfaces, mirroring EhViewer's discovery entries.
    add(SiteSectionSpec(id = "latest", title = "最新画廊", defaultSort = FeedSort.NEWEST))
    add(SiteSectionSpec(id = "popular", title = "热门画廊", defaultSort = FeedSort.POPULAR))
    add(SiteSectionSpec(id = "toplist", title = "排行榜", subtitle = "站内评分与浏览榜"))
    add(
        SiteSectionSpec(
            id = "watched", title = "我的关注", subtitle = "已关注的画廊更新", requiresAuth = true,
            groupTitle = "原站账号", accountList = SiteAccountList.SUBSCRIPTIONS,
        ),
    )
    add(accountSection("favorites", "原站收藏夹", SiteAccountList.FAVORITES))
    EhSharedEngine.CATEGORIES.forEach { (key, title) ->
        add(SiteSectionSpec(id = key, title = title, category = key, defaultSort = FeedSort.NEWEST))
    }
}

internal fun ehBuildDescriptor(
    id: SiteId,
    displayName: String,
    defaultHost: String,
    accessNote: String?,
    requiresAuthGate: Boolean,
): SiteDescriptor = SiteDescriptor(
    id = id,
    displayName = displayName,
    shortName = displayName,
    primaryKind = MediaKind.COMIC,
    supportedKinds = setOf(MediaKind.COMIC),
    defaultHost = defaultHost,
    capabilities = EhSharedEngine.CAPABILITIES,
    accessNote = accessNote,
    nativeTagSettingsUrl = "https://$defaultHost/mytags",
    feedSorts = listOf(FeedSort.NEWEST),
    sections = ehBuildSections(),
    searchScopes = listOf(SearchScope.ALL, SearchScope.TAG, SearchScope.AUTHOR, SearchScope.CHARACTER),
    supportedFilters = EhSharedEngine.SUPPORTED_FILTERS,
    networkProfile = SiteNetworkProfile(
        userAgent = SiteNetworkProfile.DEFAULT_MOBILE_UA,
        referer = "https://$defaultHost/",
        mediaReferer = "https://$defaultHost/",
        mediaDomains = setOf("ehgt.org", "hath.network"),
        disableFeedSnapshot = requiresAuthGate,
        requiresAuthGate = requiresAuthGate,
    ),
)

internal val EH_CATEGORY_ALIASES: Map<String, String> = mapOf(
    "doujinshi" to "2",
    "manga" to "4",
    "artist cg" to "8",
    "artistcg" to "8",
    "game cg" to "16",
    "gamecg" to "16",
    "western" to "512",
    "non-h" to "256",
    "image set" to "32",
    "imageset" to "32",
    "cosplay" to "64",
    "asian porn" to "128",
    "misc" to "1",
)
