package com.raven.app.sites.video

import com.raven.app.core.model.AdvancedFilterField
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.model.VideoStream
import com.raven.app.core.sitespi.DirectorySource
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.VideoSource
import org.jsoup.nodes.Document

/**
 * Pornhub (`www.pornhub.com` / `pornhub.com`) — Dual desktop (`li.pcVideoListItem`)
 * and mobile (`li[data-video-vkey]`) DOM parser with `mediaDefinitions` HLS/MP4 extraction
 * and `/video/get_media` fallback resolution.
 */
class PornhubSitePlugin @JvmOverloads constructor(
    private val http: HttpClientAdapter,
    private val rateLimitBackoffMs: Long = 1_000L,
) : SitePlugin {

    override val descriptor: SiteDescriptor = DESCRIPTOR
    override suspend fun workFeatures() = VideoSiteSupport.embeddedDiscussion

    override val feedSource: FeedSource = buildPornhubFeedSource(http, rateLimitBackoffMs, DESCRIPTOR)

    override val searchSource: SearchSource = buildPornhubSearchSource(DESCRIPTOR, feedSource)

    override val videoSource: VideoSource = buildPornhubVideoSource(http, rateLimitBackoffMs)

    override val directorySource: DirectorySource = buildPornhubDirectorySource(http, rateLimitBackoffMs)

    override val linkResolver: LinkResolver = buildPornhubLinkResolver()

    companion object {
        const val BASE_URL: String = "https://www.pornhub.com"

        val SEARCH_SORTS: List<FeedSort> = listOf(
            FeedSort.RELEVANCE,
            FeedSort.NEWEST,
            FeedSort.VIEWS,
            FeedSort.RATING,
            FeedSort.DURATION,
        )

        val DESCRIPTOR: SiteDescriptor = SiteDescriptor(
            id = SiteId.PORNHUB,
            displayName = "Pornhub",
            shortName = "Pornhub",
            primaryKind = MediaKind.VIDEO,
            defaultHost = "www.pornhub.com",
            mirrorHosts = listOf("pornhub.com"),
            capabilities = setOf(
                SiteCapability.FEED,
                SiteCapability.EXPLORE,
                SiteCapability.SEARCH,
                SiteCapability.ADVANCED_SEARCH,
                SiteCapability.DIRECTORY,
                SiteCapability.TAGS,
                SiteCapability.AUTHORS,
                SiteCapability.COMMENTS,
                SiteCapability.RELATED,
                SiteCapability.STREAM_QUALITIES,
            ),
            feedSorts = listOf(FeedSort.NEWEST, FeedSort.TRENDING, FeedSort.VIEWS, FeedSort.RATING, FeedSort.DURATION),
            sections = listOf(
                SiteSectionSpec("newest", "最新", "刚发布的视频", defaultSort = FeedSort.NEWEST),
                SiteSectionSpec("featured", "热门精选", defaultSort = FeedSort.TRENDING),
                SiteSectionSpec("mostviewed", "最多播放", defaultSort = FeedSort.VIEWS),
                SiteSectionSpec("toprated", "评分最高", defaultSort = FeedSort.RATING),
                SiteSectionSpec("longest", "最长时长", defaultSort = FeedSort.DURATION),
                SiteSectionSpec("categories", "分类索引", isDirectory = true),
                SiteSectionSpec("pornstars", "演员列表", isDirectory = true),
                SiteSectionSpec("channels", "频道列表", isDirectory = true),
                SiteSectionSpec("playlists", "公开播放列表", "每个列表展示原站首批公开视频", isDirectory = true),
            ),
            searchScopes = listOf(SearchScope.ALL, SearchScope.TAG, SearchScope.AUTHOR),
            supportedFilters = setOf(
                AdvancedFilterField.DURATION,
                AdvancedFilterField.RATING,
            ),
            networkProfile = SiteNetworkProfile(
                userAgent = SiteNetworkProfile.DEFAULT_MOBILE_UA,
                referer = "$BASE_URL/",
                mediaReferer = "$BASE_URL/",
                mediaDomains = setOf("phncdn.com"),
            ),
            featuredSectionIds = listOf("newest", "featured", "categories", "pornstars", "channels"),
        )

        fun resolveFeedUrl(request: FeedRequest, baseUrl: String = BASE_URL): String =
            PornhubRoutes.resolveFeedUrl(request, baseUrl)

        fun resolveAuthorCandidateUrls(
            request: FeedRequest,
            baseUrl: String = BASE_URL,
        ): List<String> = PornhubRoutes.resolveAuthorCandidateUrls(request, baseUrl)

        fun feedTitle(request: FeedRequest): String = PornhubRoutes.feedTitle(request)

        fun extractViewKey(raw: String): String? = PornhubRoutes.extractViewKey(raw)

        fun parseCards(doc: Document, baseUrl: String = BASE_URL): List<MediaItem> =
            PornhubParser.parseCards(doc, baseUrl)

        fun extractStreams(doc: Document): List<VideoStream> =
            PornhubParser.extractStreams(doc)

        fun parseDetail(
            doc: Document,
            canonicalUrl: String,
            baseUrl: String,
            streams: List<VideoStream>,
        ): VideoDetail = PornhubParser.parseDetail(doc, canonicalUrl, baseUrl, streams)

        fun totalPages(doc: Document, currentPage: Int): Int =
            PornhubParser.totalPages(doc, currentPage)

        fun looksEmpty(doc: Document): Boolean =
            PornhubParser.looksEmpty(doc)
    }
}
