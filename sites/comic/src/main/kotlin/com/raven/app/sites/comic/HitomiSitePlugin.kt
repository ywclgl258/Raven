package com.raven.app.sites.comic

import com.raven.app.core.model.AdvancedFilterField
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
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
import kotlinx.serialization.json.JsonObject

/**
 * Hitomi (`SiteId.HITOMI`) plugin reading public binary `.nozomi` indexes via HTTP 206 Range requests,
 * 464-byte SHA-256 disk B-Tree keyword search, regex-only `gg.js` routing (ZERO JS evaluation),
 * and `galleries/<id>.js` JSON metadata.
 */
class HitomiSitePlugin @JvmOverloads constructor(
    internal val httpClient: HttpClientAdapter,
    internal val clockMs: () -> Long = System::currentTimeMillis,
) : SitePlugin {

    override val descriptor: SiteDescriptor = DESCRIPTOR

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    internal val parser = HitomiParser(descriptor, json)
    internal val routingCache = LruCache<String, RoutingConfig>(
        maxEntries = 1,
        ttlMs = GG_ROUTING_TTL_MS,
        clockMs = clockMs,
    )
    internal val indexVersionCache = LruCache<String, String>(
        maxEntries = 1,
        ttlMs = GG_ROUTING_TTL_MS,
        clockMs = clockMs,
    )
    internal val detailCache = LruCache<String, JsonObject>(maxEntries = 128, clockMs = clockMs)
    internal val searchCache = LruCache<String, HitomiSearchPage>(
        maxEntries = 8,
        ttlMs = SEARCH_CACHE_TTL_MS,
        clockMs = clockMs,
    )

    override val feedSource: FeedSource = hitomiFeedSource(this)
    override val searchSource: SearchSource = hitomiSearchSource(this)
    override suspend fun workFeatures() = comicBookFeatures
    override val gallerySource: GallerySource = hitomiGallerySource(this)
    override val linkResolver: LinkResolver = hitomiLinkResolver(this)

    // -------------------------------------------------------------------------
    // Pure Protocol Parsers (Exposed Internal/Public for Direct Testing)
    // -------------------------------------------------------------------------

    data class RoutingConfig(
        val prefix: String,
        val defaultServer: Int,
        val overrides: Map<Int, Int>,
    ) {
        fun bucket(hash: String): Int {
            if (!SHA256_HASH_REGEX.matches(hash)) {
                throw SiteException.ParseError("Hitomi 图片散列无效：$hash", siteId = SiteId.HITOMI)
            }
            val hex = hash.takeLast(1) + hash.takeLast(3).take(2)
            return hex.toInt(16)
        }

        fun imageUrl(hash: String): String {
            val b = bucket(hash)
            val server = 1 + (overrides[b] ?: defaultServer)
            return "https://w$server.gold-usergeneratedcontent.net/$prefix$b/$hash.webp"
        }

        fun thumbUrl(hash: String): String {
            val b = bucket(hash)
            val serverChar = ('a'.code + (overrides[b] ?: defaultServer)).toChar()
            val dir1 = hash.takeLast(1)
            val dir2 = hash.takeLast(3).take(2)
            return "https://${serverChar}tn.gold-usergeneratedcontent.net/webpbigtn/$dir1/$dir2/$hash.webp"
        }
    }

    data class BTreeNode(
        val keys: List<ByteArray>,
        val data: List<Pair<Long, Int>>,
        val children: List<Long>,
    )

    data class SearchTerm(
        val excluded: Boolean,
        val value: String,
    )

    internal data class BinaryPayload(val bytes: ByteArray, val totalBytes: Long)

    companion object {
        const val CDN_BASE: String = "https://ltn.gold-usergeneratedcontent.net"
        const val PAGE_SIZE: Int = 12
        const val PAGE_BYTES: Int = PAGE_SIZE * 4
        const val BTREE_NODE_BYTES: Int = 464

        internal const val ROUTING_CACHE_KEY = "gg"
        internal const val GG_ROUTING_TTL_MS = 10 * 60 * 1000L
        internal const val SEARCH_CACHE_TTL_MS = 3 * 60 * 1000L
        internal const val MAX_CACHED_SEARCH_RESULTS = 50_000
        internal const val MAX_RANGE_OFFSET = 1_000_000_000_000L
        internal const val MAX_BTREE_DEPTH = 16
        internal const val MAX_PAGE = 1_000_000
        internal const val CONCURRENT_METADATA_PERMITS = 3
        internal const val MAX_RELATED_ITEMS = 6

        internal val CONTENT_RANGE_REGEX = Regex("""bytes (\d+)-(\d+)/(\d+)""")
        internal val INDEX_VERSION_REGEX = Regex("""^[0-9]{1,24}$""")
        internal val SHA256_HASH_REGEX = Regex("""^[0-9a-f]{64}$""")
        internal val GALLERY_PATH_REGEX = Regex("""^/(?:galleries/(\d+)|(?:doujinshi|manga|cg|gamecg|artistcg|imageset)/[^/]+-(\d+))\.html$""")
        internal val READER_PATH_REGEX = Regex("""^/reader/(\d+)\.html$""")
        internal val HITOMI_TERM_SEPARATOR_REGEX = Regex("[_\\s]+")

        internal val POPULAR_SECTION_PERIODS: Map<String, String> = mapOf(
            "popular_today" to "today",
            "popular_week" to "week",
            "popular_month" to "month",
            "popular" to "year",
        )

        val CATEGORIES: LinkedHashMap<String, String> = linkedMapOf(
            "doujinshi" to "同人志",
            "manga" to "漫画",
            "artistcg" to "画师 CG",
            "gamecg" to "游戏 CG",
            "imageset" to "图集",
        )

        val SUPPORTED_FILTERS: Set<AdvancedFilterField> = setOf(
            AdvancedFilterField.INCLUDE_TAGS,
            AdvancedFilterField.EXCLUDE_TAGS,
            AdvancedFilterField.CATEGORY,
            AdvancedFilterField.LANGUAGE,
        )

        val DESCRIPTOR: SiteDescriptor = SiteDescriptor(
            id = SiteId.HITOMI,
            displayName = "Hitomi",
            shortName = "Hitomi",
            primaryKind = MediaKind.COMIC,
            supportedKinds = setOf(MediaKind.COMIC),
            defaultHost = "hitomi.la",
            capabilities = setOf(
                SiteCapability.FEED,
                SiteCapability.EXPLORE,
                SiteCapability.SEARCH,
                SiteCapability.ADVANCED_SEARCH,
                SiteCapability.TAGS,
                SiteCapability.AUTHORS,
                SiteCapability.CHARACTERS,
                SiteCapability.RELATED,
                SiteCapability.LANGUAGE_FILTER,
                SiteCapability.LISTING_TAGS,
                SiteCapability.SERVER_EXCLUDE_TAGS,
            ),
            feedSorts = listOf(FeedSort.NEWEST, FeedSort.OLDEST, FeedSort.POPULAR),
            sections = buildList {
                add(SiteSectionSpec(id = "latest", title = "最新画廊", defaultSort = FeedSort.NEWEST))
                add(SiteSectionSpec(id = "popular_today", title = "今日热门", defaultSort = FeedSort.POPULAR))
                add(SiteSectionSpec(id = "popular_week", title = "本周热门", defaultSort = FeedSort.POPULAR))
                add(SiteSectionSpec(id = "popular_month", title = "本月热门", defaultSort = FeedSort.POPULAR))
                add(SiteSectionSpec(id = "popular", title = "年度热门", defaultSort = FeedSort.POPULAR))
                CATEGORIES.forEach { (key, label) ->
                    add(SiteSectionSpec(id = key, title = label, category = key, defaultSort = FeedSort.NEWEST))
                }
            },
            searchScopes = listOf(SearchScope.ALL, SearchScope.TAG, SearchScope.AUTHOR, SearchScope.CHARACTER),
            supportedFilters = SUPPORTED_FILTERS,
            networkProfile = SiteNetworkProfile(
                userAgent = SiteNetworkProfile.DEFAULT_MOBILE_UA,
                referer = "https://hitomi.la/",
                mediaReferer = "https://hitomi.la/",
                apiBase = CDN_BASE,
                apiHosts = setOf("ltn.gold-usergeneratedcontent.net"),
                mediaDomains = setOf("gold-usergeneratedcontent.net"),
            ),
        )

        fun parseGgRouting(script: String): RoutingConfig = HitomiProtocol.parseGgRouting(script)

        fun decodeNozomiIds(bytes: ByteArray): List<Int> = HitomiProtocol.decodeNozomiIds(bytes)

        fun orderedMatches(bytes: ByteArray, matches: Set<Int>): List<Int> =
            HitomiProtocol.orderedMatches(bytes, matches)

        fun parseBTreeNode(bytes: ByteArray): BTreeNode = HitomiProtocol.parseBTreeNode(bytes)

        fun compareUnsignedBytes(left: ByteArray, right: ByteArray): Int =
            HitomiProtocol.compareUnsignedBytes(left, right)

        fun sha256Prefix4(term: String): ByteArray = HitomiProtocol.sha256Prefix4(term)

        fun parseTerms(query: String): List<SearchTerm> = HitomiProtocol.parseTerms(query)

        fun nozomiUrl(facet: String, popular: Boolean = false): String = HitomiProtocol.nozomiUrl(facet, popular)
    }
}
