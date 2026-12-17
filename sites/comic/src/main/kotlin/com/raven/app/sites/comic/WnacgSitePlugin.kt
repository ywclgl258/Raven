package com.raven.app.sites.comic

import com.raven.app.core.model.AdvancedFilterField
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.GallerySource
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.LruCache
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.SitePlugin
import kotlinx.serialization.json.Json

/**
 * WNACG (`SiteId.WNACG`) comic plugin.
 * Enforces [SiteNetworkProfile.DESKTOP_WINDOWS_UA] on every request (desktop vs mobile markup differ),
 * reads slide page_url data and legacy `document.writeln`
 * wrapped `imglist` arrays, and strips the trailing `/themes/weitu/images/bg/shoucang.jpg` reminder.
 */
class WnacgSitePlugin(
    internal val httpClient: HttpClientAdapter,
) : SitePlugin {

    override val descriptor: SiteDescriptor = DESCRIPTOR

    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    internal val json = Json {
        isLenient = true
        allowTrailingComma = true
    }
    internal val imageListCache = LruCache<String, List<String>>(maxEntries = 16)

    internal data class PageIdentity(val canonical: String, val index: Int)

    override val feedSource: FeedSource = wnacgFeedSource(this)

    override val searchSource: SearchSource = wnacgSearchSource(this)

    override suspend fun workFeatures() = comicBookFeatures
    override val gallerySource: GallerySource = wnacgGallerySource(this)

    override val linkResolver: LinkResolver = wnacgLinkResolver(this)

    companion object {
        const val FAVORITE_REMINDER_PATH: String = "/themes/weitu/images/bg/shoucang.jpg"
        internal const val DUAL_MERGE_PAGE_SIZE = 12

        val COVER_HOSTS: Set<String> = setOf("t2.wnimg1.ru", "t3.wnimg1.ru", "t4.qy0.ru")
        val IMAGE_HOST_LIST: List<String> = listOf("img2.wnimg1.ru", "img5.wnimg1.ru", "img5.qy0.ru")
        val IMAGE_HOSTS: Set<String> = IMAGE_HOST_LIST.toSet()
        internal val EMPTY_STATE_MARKERS: List<String> = listOf("沒有找到", "没有找到", "沒有相符", "没有相符")
        internal val PAGE_SHELL_MARKERS: List<String> = listOf(
            "wnacg", "紳士漫畫", "绅士漫画", "themes/weitu", "bodywrap", "gallary_item", "paginator", "albums-index",
        )

        internal fun isWnacgPageShell(doc: org.jsoup.nodes.Document, body: String): Boolean =
            PAGE_SHELL_MARKERS.any { marker ->
                body.contains(marker, ignoreCase = true) || doc.title().contains(marker, ignoreCase = true)
            }
        internal val COVER_HOST_REGEX = Regex("""^t\d+\.(?:wnimg1|qy0)\.ru$""", RegexOption.IGNORE_CASE)
        internal val IMAGE_HOST_REGEX = Regex("""^(?:img|t)\d+\.(?:wnimg1|qy0)\.ru$""", RegexOption.IGNORE_CASE)

        val CATEGORIES: LinkedHashMap<String, String> = linkedMapOf(
            "5" to "同人志",
            "6" to "单行本",
            "7" to "杂志短篇",
            "16" to "CG画集",
            "19" to "韩漫",
            "3" to "Cosplay",
        )

        internal val ALL_CATEGORY_NAMES: Map<String, String> = CATEGORIES + mapOf(
            "1" to "同人志·汉化",
            "12" to "同人志·日语",
            "9" to "单行本·汉化",
            "13" to "单行本·日语",
            "10" to "杂志短篇·汉化",
            "14" to "杂志短篇·日语",
            "20" to "韩漫·汉化",
        )

        internal val ALL_VALID_CATEGORY_IDS: Set<String> = ALL_CATEGORY_NAMES.keys

        internal val DUAL_LANGUAGE_CATEGORY_PAIRS: Map<String, Pair<String, String>> = mapOf(
            "5" to ("1" to "12"),
            "6" to ("9" to "13"),
            "7" to ("10" to "14"),
        )

        internal val GALLERY_PATH_REGEX =
            Regex("""^/photos-(?:index|gallery|slide|list)(?:-page-[0-9]+)?-aid-([1-9][0-9]*)(?:-page-[0-9]+)?\.html$""")
        internal val CATALOG_PATH_REGEX = Regex("""^/albums-index-page-([1-9][0-9]*)\.html$""")
        internal val TAG_PATH_REGEX = Regex("""^/albums-index(?:-page-([1-9][0-9]*))?-tag-(.+)\.html$""")
        internal val CATE_PATH_REGEX = Regex("""^/albums-index(?:-page-([1-9][0-9]*))?-cate-([1-9][0-9]*)\.html$""")
        internal val CARD_COUNT_REGEX = Regex("""([0-9][0-9,]*)\s*[張张][圖图]片""")
        internal val CARD_DATE_REGEX = Regex("""(\d{4}-\d{2}-\d{2})""")
        internal val DETAIL_COUNT_REGEX = Regex("""^([0-9][0-9,]*)""")
        internal val IMAGE_EXTENSION_REGEX = Regex("""\.(?:jpe?g|png|webp|gif|avif)$""", RegexOption.IGNORE_CASE)

        private const val QUOTED = """(?:"(?:[^"\\]|\\.)*+"|'(?:[^'\\]|\\.)*+')"""
        internal val IMGLIST_DECLARATION_REGEX = Regex("""\b(?:var|let|const)\s+imglist\s*=\s*\[""")
        internal val WRITTEN_IMGLIST_REGEX =
            Regex("""(?m)^[ \t]*document\.writeln\((".*\bvar imglist\s*=.*")\);[ \t]*$""")
        internal val IMAGE_ENTRY_REGEX = Regex("""\{((?:$QUOTED|[^\{\}"'])*+)\}""")
        internal val IMAGE_FIELD_REGEX =
            Regex("""(?:^|,)\s*(?:url|'url'|"url")\s*:\s*(?:fast_img_host\s*\+\s*)?($QUOTED)|$QUOTED""")

        val DESCRIPTOR: SiteDescriptor = SiteDescriptor(
            id = SiteId.WNACG,
            displayName = "WNACG",
            shortName = "WNACG",
            primaryKind = MediaKind.COMIC,
            supportedKinds = setOf(MediaKind.COMIC),
            defaultHost = "www.wnacg.com",
            mirrorHosts = listOf("wnacg.com"),
            capabilities = setOf(
                SiteCapability.FEED,
                SiteCapability.EXPLORE,
                SiteCapability.SEARCH,
                SiteCapability.TAGS,
                SiteCapability.AUTHORS,
                SiteCapability.RELATED,
                SiteCapability.LANGUAGE_FILTER,
            ),
            feedSorts = listOf(FeedSort.NEWEST),
            sections = buildList {
                add(SiteSectionSpec(id = "latest", title = "最新画廊", defaultSort = FeedSort.NEWEST))
                CATEGORIES.forEach { (key, title) ->
                    val group = "双语分类".takeIf { key in DUAL_LANGUAGE_CATEGORY_PAIRS }
                    add(SiteSectionSpec(id = key, title = title, category = key, groupTitle = group))
                }
            },
            searchScopes = listOf(SearchScope.ALL, SearchScope.TAG, SearchScope.AUTHOR),
            supportedFilters = setOf(AdvancedFilterField.CATEGORY, AdvancedFilterField.LANGUAGE),
            networkProfile = SiteNetworkProfile(
                userAgent = SiteNetworkProfile.DESKTOP_WINDOWS_UA,
                referer = "https://www.wnacg.com/",
                mediaReferer = "https://www.wnacg.com/",
                mediaDomains = COVER_HOSTS + IMAGE_HOSTS + setOf("wnimg1.ru", "qy0.ru"),
            ),
        )
    }
}
