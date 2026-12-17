package com.raven.app.sites.comic

import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.CommentAvatar
import com.raven.app.core.model.CommentItem
import com.raven.app.core.model.DiscussionLayout
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.ReaderMenuLayout
import com.raven.app.core.model.ReaderSection
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.model.TagRef
import com.raven.app.core.model.WorkLayout
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.GallerySource
import com.raven.app.core.sitespi.HostRouter
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.ImageUnscrambler
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.LruCache
import com.raven.app.core.sitespi.MirrorLeaseRouter
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.SeriesSource
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.readOnlyDiscussion

/**
 * JMComic (`SiteId.JMCOMIC`) comic plugin.
 * Routes traffic across the 4 verified public mirrors via a 10-minute route-keyed [MirrorLeaseRouter],
 * supports multi-chapter albums (`#chapters`), and exposes [JmcomicStripMath] via [imageUnscrambler]
 * with per-page `unscrambleSeed` and `stripCount`.
 */
class JmcomicSitePlugin @JvmOverloads constructor(
    internal val httpClient: HttpClientAdapter,
    clockMs: () -> Long = System::currentTimeMillis,
) : SitePlugin {

    override val descriptor: SiteDescriptor = DESCRIPTOR

    internal val mirrorProbeUrls: List<String> get() = mirrorRouter.candidateHosts().map { "https://$it/albums?o=mr" }

    internal val mirrorRouter: MirrorLeaseRouter = MirrorLeaseRouter(
        hosts = ALL_HOSTS,
        leaseDurationMs = MirrorLeaseRouter.DEFAULT_LEASE_DURATION_MS,
        clockMs = clockMs,
        probeHost = { host -> this.probeMirror(host) },
    )

    internal val chapterCache = LruCache<String, ParsedChapter>(maxEntries = 16, clockMs = clockMs)
    internal val routeLock = Any()
    internal var lastObservedRouteKey: String? = null
    internal val htmlParser = JmcomicHtmlParser(
        descriptor = descriptor,
        parseIdentity = { url -> this.parseIdentity(url) },
        parseFeedLink = { url -> this.parseFeedLink(url) },
        validateMediaUrl = { base, raw -> this.validateMediaUrl(base, raw) },
        canonicalResourceUrl = { identity -> this.canonicalResourceUrl(identity) },
        buildPageUrl = { chapterId, pageIndex -> this.buildPageUrl(chapterId, pageIndex) },
    )

    override val hostRouter: HostRouter = mirrorRouter

    override val imageUnscrambler: ImageUnscrambler = JmcomicStripMath

    override val seriesSource: SeriesSource = jmcomicSeriesSource(this)

    override val feedSource: FeedSource = jmcomicFeedSource(this)

    override val searchSource: SearchSource = jmcomicSearchSource(this)

    override val gallerySource: GallerySource = jmcomicGallerySource(this)

    override val linkResolver: LinkResolver = jmcomicLinkResolver(this)
    override val commentSource = albumComments()
    override suspend fun workFeatures() = readOnlyDiscussion(
        commentSource,
        WorkLayout(
            menu = ReaderMenuLayout(toolbar = listOf(
                ReaderSection.CATALOG, ReaderSection.COMMENTS, ReaderSection.MODE,
                ReaderSection.SPREAD, ReaderSection.SETTINGS,
            )),
            discussion = DiscussionLayout(avatar = CommentAvatar.HIDDEN),
        ),
    )

    internal data class ResourceIdentity(val kind: String, val id: String)
    internal data class Episode(val id: String, val title: String)
    internal data class ParsedAlbum(
        val item: MediaItem,
        val readingId: String,
        val episodes: List<Episode>,
        val description: String,
        val tags: List<TagRef> = emptyList(),
        val authors: List<AuthorRef> = emptyList(),
        val characters: List<TagRef> = emptyList(),
        val related: List<MediaItem> = emptyList(),
        val comments: List<CommentItem> = emptyList(),
    )
    internal data class ParsedPage(
        val imageUrl: String,
        val stripCount: Int,
        val unscrambleSeed: String?,
    )
    internal data class ParsedChapter(
        val id: String,
        val title: String,
        val referer: String,
        val pages: List<ParsedPage>,
    )

    companion object {
        const val CHAPTERS_FRAGMENT: String = "chapters"
        const val CHAPTERS_SECTION: String = "chapters"

        internal const val CATALOGUE_PATH = "/albums"
        internal const val SEARCH_PATH = "/search/photos"
        internal const val MAX_REDIRECTS = 3
        internal val CHALLENGE_STATUS_CODES: Set<Int> = setOf(403, 503)
        internal const val MAX_DOCUMENT_BYTES = 4 * 1024 * 1024
        internal const val MIRROR_TIMEOUT_MS = 5_000L

        val ALL_HOSTS: List<String> = listOf(
            "jmcomic-zzz.one",
            "18comic.ink",
            "jmcomic-zzz.org",
            "18comic.vip",
        )

        val CDN_HOST_LIST: List<String> = listOf(
            "cdn-msp.18comic.ink",
            "cdn-msp2.18comic.ink",
            "cdn-msp3.18comic.ink",
            "cdn-msp.jmcomic-zzz.one",
            "cdn-msp2.jmcomic-zzz.one",
            "cdn-msp3.jmcomic-zzz.one",
        )
        val CDN_HOSTS: Set<String> = CDN_HOST_LIST.toSet()
        internal val CDN_HOST_REGEX = Regex(
            """^cdn-msp\d*\.(?:18comic\.(?:ink|vip)|jmcomic-zzz\.(?:one|org))$""",
            RegexOption.IGNORE_CASE,
        )

        val CATEGORIES: LinkedHashMap<String, String> = linkedMapOf(
            "doujin" to "同人",
            "single" to "单本",
            "short" to "短篇",
            "hanman" to "韩漫",
            "another" to "其他",
        )
        internal val CATEGORY_SLUGS: Set<String> = CATEGORIES.keys

        internal val REDIRECT_CODES: Set<Int> = setOf(301, 302, 303, 307, 308)
        internal val RESOURCE_PATH_REGEX = Regex("""^/(album|photo)/([1-9][0-9]*)(?:/[^/]+)?/?$""")
        internal val POSITIVE_ID_REGEX = Regex("""^[1-9][0-9]*$""")

        val SEARCH_SORTS: List<FeedSort> = listOf(
            FeedSort.RELEVANCE,
            FeedSort.NEWEST,
            FeedSort.VIEWS,
            FeedSort.LIKES,
            FeedSort.POPULAR,
        )

        internal fun sortToQueryParam(sort: FeedSort): String? = when (sort) {
            FeedSort.NEWEST -> "mr"
            FeedSort.VIEWS -> "mv"
            FeedSort.LIKES -> "tf"
            FeedSort.POPULAR -> "mp"
            else -> null
        }

        internal fun parseSortQueryParam(raw: String?): FeedSort? = when (raw?.lowercase()) {
            "mr" -> FeedSort.NEWEST
            "mv" -> FeedSort.VIEWS
            "tf" -> FeedSort.LIKES
            "mp" -> FeedSort.POPULAR
            else -> null
        }

        internal val POPULAR_SECTION = SiteSectionSpec("popular", "热门排行", defaultSort = FeedSort.POPULAR)

        val DESCRIPTOR: SiteDescriptor = SiteDescriptor(
            id = SiteId.JMCOMIC,
            displayName = "JMComic",
            shortName = "JMComic",
            primaryKind = MediaKind.COMIC,
            supportedKinds = setOf(MediaKind.COMIC, MediaKind.SERIAL_COMIC),
            defaultHost = ALL_HOSTS.first(),
            mirrorHosts = ALL_HOSTS.drop(1),
            capabilities = setOf(
                SiteCapability.FEED,
                SiteCapability.EXPLORE,
                SiteCapability.SEARCH,
                SiteCapability.TAGS,
                SiteCapability.AUTHORS,
                SiteCapability.CHARACTERS,
                SiteCapability.COMMENTS,
                SiteCapability.RELATED,
                SiteCapability.MIRRORS,
                SiteCapability.LISTING_TAGS,
            ),
            accessNote = "自动选择镜像",
            feedSorts = listOf(FeedSort.NEWEST, FeedSort.VIEWS, FeedSort.LIKES, FeedSort.POPULAR, FeedSort.RELEVANCE),
            sections = buildList {
                add(SiteSectionSpec(id = "latest", title = "最新漫画", defaultSort = FeedSort.NEWEST))
                add(POPULAR_SECTION)
                CATEGORIES.forEach { (key, title) ->
                    add(SiteSectionSpec(id = key, title = title, category = key, defaultSort = FeedSort.NEWEST))
                }
            },
            searchScopes = listOf(SearchScope.ALL, SearchScope.TAG, SearchScope.AUTHOR, SearchScope.CHARACTER),
            networkProfile = SiteNetworkProfile(
                userAgent = SiteNetworkProfile.DEFAULT_MOBILE_UA,
                referer = "https://${ALL_HOSTS.first()}/",
                mediaReferer = "https://${ALL_HOSTS.first()}/",
                mediaDomains = CDN_HOSTS + setOf("jmcomic-zzz.org", "18comic.vip"),
            ),
        )
    }
}
