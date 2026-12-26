package com.raven.app.sites.novel

import com.raven.app.core.model.AdvancedFilterField
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.sitespi.CopyAppProtocol
import com.raven.app.core.sitespi.copyAccountSections
import java.util.Locale

internal object CopynovelDescriptor {
    const val BASE_URL: String = "https://www.mangacopy.com"
    const val HOST: String = "www.mangacopy.com"
    const val API_BASE: String = "https://api.copy202601.com/api/v3"

    val THEMES: List<Pair<String, String>> = listOf(
        "aiqing" to "爱情",
        "qihuan" to "奇幻",
        "maoxian" to "冒险",
        "xiaoyuan" to "校园",
        "huanlexiang" to "欢乐向",
        "baihe" to "百合",
        "kehuan" to "科幻",
        "qingchun" to "青春",
        "xuanyi" to "悬疑",
        "zhiyu" to "治愈",
        "chuanyue" to "穿越",
        "danmei" to "耽美",
        "mofa" to "魔法",
        "zhandou" to "战斗",
        "yishijie" to "异世界",
        "zhichang" to "职场",
        "qita" to "其他",
    )

    // Older saved filters may contain a Chinese label instead of a section slug.
    private val legacyLabels = mapOf(
        "生活" to "shenghuo", "萌系" to "mengxi", "神鬼" to "shengui", "格斗" to "gedou", "东方" to "dongfang",
    )

    private val ASCII_SLUG_REGEX = Regex("""^[a-z0-9_-]{2,40}$""")

    val THEMES_SECTION = SiteSectionSpec(
        id = "themes",
        title = "题材分类",
        subtitle = "按题材浏览拷贝轻小说",
        mediaKind = MediaKind.NOVEL,
        isDirectory = true,
    )

    val SECTIONS: List<SiteSectionSpec> = buildList {
        add(
            SiteSectionSpec(
                id = "popular",
                title = "人气热门",
                subtitle = "高人气轻小说排行",
                defaultSort = FeedSort.POPULAR,
                mediaKind = MediaKind.NOVEL,
            ),
        )
        add(
            SiteSectionSpec(
                id = "latest",
                title = "最近更新",
                subtitle = "最新更新的轻小说作品",
                defaultSort = FeedSort.NEWEST,
                mediaKind = MediaKind.NOVEL,
            ),
        )
        addAll(copyAccountSections)
        add(THEMES_SECTION)
        THEMES.forEach { (slug, label) ->
            val id = "theme_$slug"
            add(
                SiteSectionSpec(
                    id = id,
                    title = label,
                    category = id,
                    mediaKind = MediaKind.NOVEL,
                    groupTitle = "题材",
                ),
            )
        }
    }

    val descriptor: SiteDescriptor = SiteDescriptor(
        id = SiteId.COPYNOVEL,
        displayName = "拷贝轻小说",
        shortName = "拷贝轻小说",
        primaryKind = MediaKind.NOVEL,
        supportedKinds = setOf(MediaKind.NOVEL),
        defaultHost = HOST,
        mirrorHosts = CopyAppProtocol.COPY_MIRROR_HOSTS,
        capabilities = setOf(
            SiteCapability.FEED,
            SiteCapability.EXPLORE,
            SiteCapability.SEARCH,
            SiteCapability.DIRECTORY,
            SiteCapability.TAGS,
            SiteCapability.COMMENTS,
            SiteCapability.AUTHORS,
            SiteCapability.AUTH,
            SiteCapability.MIRRORS,
            SiteCapability.LISTING_TAGS,
        ),
        accessNote = "与拷贝漫画共享登录状态。小说收藏仅保存在本地，分卷阅读权限以原站为准",
        feedSorts = listOf(FeedSort.POPULAR, FeedSort.NEWEST),
        sections = SECTIONS,
        featuredSectionIds = listOf("popular", "latest"),
        searchScopes = listOf(SearchScope.ALL, SearchScope.TAG, SearchScope.AUTHOR),
        supportedFilters = setOf(AdvancedFilterField.CATEGORY),
        networkProfile = SiteNetworkProfile(
            userAgent = SiteNetworkProfile.DEFAULT_MOBILE_UA,
            referer = "$BASE_URL/",
            mediaReferer = "$BASE_URL/",
            apiBase = API_BASE,
            apiHosts = CopyAppProtocol.COPY_API_HOSTS.toSet(),
            mediaDomains = CopyAppProtocol.COPY_MEDIA_DOMAINS,
            pageIntervalMs = 800L,
            imageIntervalMs = 150L,
        ),
    )

    fun resolveThemeSlug(raw: String?, dynamicThemes: List<Pair<String, String>> = emptyList()): String? {
        val cleaned = raw?.trim()?.removePrefix("theme_")?.trim().orEmpty()
        if (cleaned.isEmpty()) return null
        (THEMES + dynamicThemes).firstOrNull {
            it.first.equals(cleaned, ignoreCase = true) || it.second.equals(cleaned, ignoreCase = true)
        }?.let { return it.first }
        legacyLabels[cleaned]?.let { return it }
        val lower = cleaned.lowercase(Locale.ROOT)
        return if (ASCII_SLUG_REGEX.matches(lower)) lower else null
    }
}
