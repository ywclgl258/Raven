package com.raven.app.sites.comic

import com.raven.app.core.model.AdvancedFilterField
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaItem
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
import com.raven.app.core.sitespi.SitePacingPolicy
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.StreamSlice
import kotlinx.coroutines.sync.Mutex
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * nhentai (`SiteId.NHENTAI`) plugin backed by the public `/api/v2/` REST API.
 * Features validated `/api/v2/cdn` server allowlisting, duplicate image extension cleanup via
 * [HtmlUrlCleaner.deduplicateImageExtension], and [DualLanguageMerger] for `CHINESE_AND_JAPANESE`.
 */
class NhentaiSitePlugin @JvmOverloads constructor(
    internal val httpClient: HttpClientAdapter,
    internal val clockMs: () -> Long = System::currentTimeMillis,
) : SitePlugin {

    override val descriptor: SiteDescriptor = DESCRIPTOR
    override val pacingPolicy = SitePacingPolicy(
        paceMediaRequests = true,
        rateLimitCooldownMs = RATE_LIMIT_COOLDOWN_MS,
        paceImageHosts = true,
    )

    internal val json = Json { ignoreUnknownKeys = true; isLenient = true }
    internal val cdnMutex = Mutex()
    internal val cdnCache = LruCache<String, NhentaiCdn>(
        maxEntries = 1,
        ttlMs = CDN_CACHE_TTL_MS,
        clockMs = clockMs,
    )
    internal val galleryCache = LruCache<String, JsonObject>(maxEntries = 32, clockMs = clockMs)
    internal val apiResponseCache = LruCache<String, JsonElement>(
        maxEntries = API_RESPONSE_CACHE_ENTRIES,
        ttlMs = API_RESPONSE_CACHE_TTL_MS,
        clockMs = clockMs,
    )
    internal val apiRequestMutex = Mutex()
    internal val dualStreamPageCache = LruCache<String, StreamSlice<MediaItem>>(
        maxEntries = 12,
        ttlMs = DUAL_STREAM_CACHE_TTL_MS,
        clockMs = clockMs,
    )

    override val feedSource: FeedSource = nhentaiFeedSource(this)
    override val searchSource: SearchSource = nhentaiSearchSource(this)
    override val commentSource = galleryComments()
    override suspend fun workFeatures() = galleryDiscussion(commentSource)
    override val gallerySource: GallerySource = nhentaiGallerySource(this)
    override val linkResolver: LinkResolver = nhentaiLinkResolver(this)

    internal data class NhentaiCdn(
        val images: List<String>,
        val thumbs: List<String>,
    )

    companion object {
        internal const val CDN_CACHE_KEY = "cdn"
        internal const val CDN_CACHE_TTL_MS = 30 * 60 * 1000L
        internal const val API_RESPONSE_CACHE_ENTRIES = 32
        internal const val API_RESPONSE_CACHE_TTL_MS = 60_000L
        internal const val RATE_LIMIT_COOLDOWN_MS = 60_000L
        internal const val DUAL_STREAM_CACHE_TTL_MS = 3 * 60 * 1000L
        internal const val DUAL_MERGE_PAGE_SIZE = 24
        internal const val MAX_CDN_ROTATION_ATTEMPTS = 3
        internal val TAG_SEPARATOR_REGEX = Regex("[_\\s]+")
        internal val CATEGORY_ALIASES: Map<String, String> = mapOf(
            "artistcg" to "artist cg",
            "artist-cg" to "artist cg",
            "gamecg" to "game cg",
            "game-cg" to "game cg",
            "imageset" to "image set",
            "image-set" to "image set",
        )

        internal fun normalizeCategory(raw: String): String {
            val lower = raw.trim().lowercase()
            return CATEGORY_ALIASES[lower] ?: lower
        }
        internal val NHENTAI_NAMESPACES = setOf(
            "tag", "artist", "character", "parody", "group", "language", "category", "pages", "uploaded",
        )
        internal const val MAX_PAGE = 1_000_000

        internal val ALLOWED_CDN_HOST_REGEX = Regex("""^[it]\d*\.nhentai\.net$""")
        internal val GALLERY_PATH_REGEX = Regex("""^/g/(\d+)/?$""")
        internal val PAGE_PATH_REGEX = Regex("""^/g/(\d+)/(\d+)/?$""")
        internal val GALLERY_SUBPATH_REGEX = Regex(
            """^galleries/(\d+)/[A-Za-z0-9_.-]+\.(?:webp|jpg|jpeg|png|gif)$""",
            RegexOption.IGNORE_CASE,
        )
        internal val DIGITS_ONLY_REGEX = Regex("""^\d+$""")
        internal val LINK_FACET_TYPES = setOf("tag", "artist", "group", "parody", "character", "language", "category")

        val CATEGORIES: LinkedHashMap<String, String> = linkedMapOf(
            "doujinshi" to "同人志",
            "manga" to "漫画",
            "artistcg" to "画师 CG",
            "gamecg" to "游戏 CG",
            "western" to "西方",
            "imageset" to "图集",
            "cosplay" to "Cosplay",
        )

        val SUPPORTED_FILTERS: Set<AdvancedFilterField> = setOf(
            AdvancedFilterField.INCLUDE_TAGS,
            AdvancedFilterField.EXCLUDE_TAGS,
            AdvancedFilterField.CATEGORY,
            AdvancedFilterField.PAGES,
            AdvancedFilterField.LANGUAGE,
        )

        val DESCRIPTOR: SiteDescriptor = SiteDescriptor(
            id = SiteId.NHENTAI,
            displayName = "nhentai",
            shortName = "nhentai",
            primaryKind = MediaKind.COMIC,
            supportedKinds = setOf(MediaKind.COMIC),
            defaultHost = "nhentai.net",
            capabilities = setOf(
                SiteCapability.FEED,
                SiteCapability.EXPLORE,
                SiteCapability.SEARCH,
                SiteCapability.ADVANCED_SEARCH,
                SiteCapability.TAGS,
                SiteCapability.AUTHORS,
                SiteCapability.CHARACTERS,
                SiteCapability.RELATED,
                SiteCapability.COMMENTS,
                SiteCapability.LANGUAGE_FILTER,
                SiteCapability.SERVER_EXCLUDE_TAGS,
            ),
            feedSorts = listOf(FeedSort.NEWEST, FeedSort.POPULAR, FeedSort.TRENDING),
            sections = buildList {
                add(SiteSectionSpec(id = "latest", title = "最新画廊", defaultSort = FeedSort.NEWEST))
                add(SiteSectionSpec(id = "popular", title = "今日热门", defaultSort = FeedSort.POPULAR))
                add(SiteSectionSpec(id = "popular_week", title = "本周热门", defaultSort = FeedSort.POPULAR))
                CATEGORIES.forEach { (key, label) ->
                    add(SiteSectionSpec(id = key, title = label, category = key, defaultSort = FeedSort.NEWEST))
                }
            },
            searchScopes = listOf(SearchScope.ALL, SearchScope.TAG, SearchScope.AUTHOR, SearchScope.CHARACTER),
            supportedFilters = SUPPORTED_FILTERS,
            networkProfile = SiteNetworkProfile(
                userAgent = SiteNetworkProfile.DEFAULT_MOBILE_UA,
                referer = "https://nhentai.net/",
                mediaReferer = "https://nhentai.net/",
                mediaDomains = setOf("nhentai.net"),
                pageIntervalMs = 1_000L,
                imageIntervalMs = 300L,
            ),
        )
    }
}
