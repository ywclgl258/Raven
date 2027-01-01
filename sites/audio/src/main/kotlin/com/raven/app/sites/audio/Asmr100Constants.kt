package com.raven.app.sites.audio

import com.raven.app.core.model.AdvancedFilterField
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteNetworkProfile

/**
 * Static constants, supported sort/filter sets and the [SiteDescriptor] for ASMR Online.
 * Kept free of I/O so every section, sort, scope and filter is deterministically unit-testable.
 */
internal object Asmr100Constants {
    val SITE_ID: SiteId = SiteId.ASMR100
    const val BASE_URL: String = "https://www.asmr-100.com"
    const val API_BASE: String = "https://api.asmr-200.com"

    /** API 节点顺序即故障切换顺序（与官网前端内置节点列表一致）。 */
    val API_BASE_CANDIDATES: List<String> = listOf(
        "https://api.asmr-200.com",
        "https://api.asmr-300.com",
        "https://api.asmr-100.com",
        "https://api.asmr.one",
    )

    val MIRROR_WEB_HOSTS: List<String> = listOf(
        "asmr-100.com",
        "www.asmr-200.com",
        "asmr-200.com",
        "www.asmr-300.com",
        "asmr-300.com",
        "www.asmr.one",
        "asmr.one",
    )

    /** 列表每页数量；与官网默认 24 一致。 */
    const val PAGE_SIZE: Int = 24
    const val DIRECTORY_PAGE_SIZE: Int = 50
    const val RELATED_PAGE_SIZE: Int = 10

    const val SECTION_LATEST: String = "latest"
    const val SECTION_RECENT: String = "recent"
    const val SECTION_POPULAR: String = "popular"
    const val SECTION_RECOMMENDER: String = "recommender"
    const val SECTION_RECOMMEND: String = "recommend"
    const val SECTION_SUBTITLED: String = "subtitled"
    const val SECTION_CHINESE: String = "chinese"
    const val SECTION_TOP_RATED: String = "top-rated"
    const val SECTION_ALL_AGES: String = "all-ages"
    const val SECTION_R15: String = "r15"
    const val SECTION_R18: String = "r18"
    const val SECTION_BINAURAL: String = "binaural"
    const val SECTION_EAR_CLEANING: String = "ear-cleaning"
    const val SECTION_WHISPER: String = "whisper"
    const val SECTION_RANDOM: String = "random"

    const val DIR_TAGS: String = "tags"
    const val DIR_VAS: String = "vas"
    const val DIR_CIRCLES: String = "circles"

    const val VA_PREFIX: String = "va:"
    const val CIRCLE_PREFIX: String = "circle:"

    val SUPPORTED_FEED_SORTS: List<FeedSort> = listOf(
        FeedSort.NEWEST,
        FeedSort.POPULAR,
        FeedSort.RATING,
        FeedSort.TRENDING,
        FeedSort.LIKES,
        FeedSort.DURATION,
        FeedSort.OLDEST,
        FeedSort.RANDOM,
    )

    val SUPPORTED_SEARCH_SORTS: List<FeedSort> = listOf(
        FeedSort.NEWEST,
        FeedSort.POPULAR,
        FeedSort.RATING,
        FeedSort.TRENDING,
        FeedSort.LIKES,
        FeedSort.DURATION,
        FeedSort.OLDEST,
    )

    val SUPPORTED_FILTERS: Set<AdvancedFilterField> = setOf(
        AdvancedFilterField.INCLUDE_TAGS,
        AdvancedFilterField.EXCLUDE_TAGS,
        AdvancedFilterField.CATEGORY,
        AdvancedFilterField.BRAND,
        AdvancedFilterField.DURATION,
        AdvancedFilterField.RATING,
        AdvancedFilterField.LANGUAGE,
    )

    val DESCRIPTOR: SiteDescriptor = SiteDescriptor(
        id = SITE_ID,
        displayName = "ASMR Online",
        shortName = "ASMR100",
        primaryKind = MediaKind.AUDIO,
        supportedKinds = setOf(MediaKind.AUDIO),
        defaultHost = "www.asmr-100.com",
        mirrorHosts = MIRROR_WEB_HOSTS,
        capabilities = setOf(
            SiteCapability.FEED,
            SiteCapability.EXPLORE,
            SiteCapability.SEARCH,
            SiteCapability.ADVANCED_SEARCH,
            SiteCapability.DIRECTORY,
            SiteCapability.TAGS,
            SiteCapability.AUTHORS,
            SiteCapability.RELATED,
            SiteCapability.AUTH,
            SiteCapability.MIRRORS,
            SiteCapability.LANGUAGE_FILTER,
            SiteCapability.LISTING_TAGS,
            SiteCapability.SERVER_EXCLUDE_TAGS,
            SiteCapability.NATIVE_AUDIO_DOWNLOADS,
        ),
        accessNote = "数据来自 ASMR Online 公开 API，支持热门作品、推荐作品、带字幕/语言/声优/社团/标签检索与直连播放；可选登录同步个性化推荐",
        feedSorts = SUPPORTED_FEED_SORTS,
        sections = asmr100Sections,
        searchScopes = listOf(SearchScope.ALL, SearchScope.TAG, SearchScope.AUTHOR),
        supportedFilters = SUPPORTED_FILTERS,
        networkProfile = SiteNetworkProfile(
            userAgent = SiteNetworkProfile.DEFAULT_MOBILE_UA,
            referer = "$BASE_URL/",
            apiBase = API_BASE,
            apiHosts = setOf(
                "api.asmr-200.com",
                "api.asmr-300.com",
                "api.asmr-100.com",
                "api.asmr.one",
            ),
            mediaDomains = setOf("kiko-play-niptan.one"),
        ),
        featuredSectionIds = listOf(SECTION_SUBTITLED, DIR_VAS, DIR_CIRCLES, SECTION_POPULAR),
    )

    val CATEGORY_SECTIONS: Set<String> = setOf(
        SECTION_SUBTITLED,
        SECTION_CHINESE,
        SECTION_ALL_AGES,
        SECTION_R15,
        SECTION_R18,
        SECTION_BINAURAL,
        SECTION_EAR_CLEANING,
        SECTION_WHISPER,
    )
}
