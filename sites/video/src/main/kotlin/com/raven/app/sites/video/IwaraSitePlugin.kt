package com.raven.app.sites.video

import com.raven.app.core.model.AdvancedFilterField
import com.raven.app.core.model.CommentAvatar
import com.raven.app.core.model.DiscussionLayout
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteAccountList
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.model.WorkLayout
import com.raven.app.core.model.accountSection
import com.raven.app.core.sitespi.AccountFolders
import com.raven.app.core.sitespi.AuthProvider
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.GallerySource
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteSessionStore
import com.raven.app.core.sitespi.VideoSource
import com.raven.app.core.sitespi.readOnlyDiscussion
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** Dual-media Iwara plugin for videos and image galleries. */
class IwaraSitePlugin @JvmOverloads constructor(
    http: HttpClientAdapter,
    sessionStore: SiteSessionStore,
    clockMs: () -> Long = System::currentTimeMillis,
    rateLimitBackoffMs: Long = 1_000L,
) : SitePlugin {
    private val session = IwaraSession(http, sessionStore)
    private val api = IwaraApi(http, session, rateLimitBackoffMs)
    private val feeds = IwaraFeedSource(api, session)

    override val descriptor: SiteDescriptor = DESCRIPTOR
    override val authProvider: AuthProvider = session
    override val accountWriter = iwaraWriter(http, sessionStore)
    override val accountFolders = AccountFolders(
        id, sessionStore, "我的播放列表", MediaKind.VIDEO, feeds::playlists, feeds::playlistVideos,
    )
    override val feedSource: FeedSource = feeds
    override val searchSource: SearchSource = feeds
    override val videoSource: VideoSource = IwaraVideoSource(api, clockMs)
    override val gallerySource: GallerySource = IwaraGallerySource(api, session)
    override val linkResolver: LinkResolver = IwaraLinkResolver
    override val commentSource = iwaraComments(api, session)
    override suspend fun workFeatures() = readOnlyDiscussion(
        commentSource, WorkLayout(discussion = DiscussionLayout(previewCount = 3, avatar = CommentAvatar.SMALL, detailCount = 12)),
    )

    companion object {
        const val BASE_URL: String = "https://www.iwara.tv"
        const val API_BASE: String = "https://apiq.iwara.tv"
        const val IMAGE_CDN: String = "https://i.iwara.tv"
        const val DEFAULT_SALT: String = "mSvL05GfEmeEmsEYfGCnVpEjYgTJraJN"

        val API_HOSTS: Set<String> = setOf("apiq.iwara.tv", "api.iwara.tv")

        private const val VIDEO_GROUP = "视频"
        private const val GALLERY_GROUP = "图库"
        private const val FOLLOWING_GROUP = "原站账号"

        val DESCRIPTOR: SiteDescriptor = SiteDescriptor(
            id = SiteId.IWARA,
            displayName = "Iwara",
            shortName = "Iwara",
            primaryKind = MediaKind.VIDEO,
            supportedKinds = setOf(MediaKind.VIDEO, MediaKind.PHOTO),
            defaultHost = "www.iwara.tv",
            mirrorHosts = listOf("iwara.tv"),
            capabilities = setOf(
                SiteCapability.FEED,
                SiteCapability.EXPLORE,
                SiteCapability.SEARCH,
                SiteCapability.ADVANCED_SEARCH,
                SiteCapability.TAGS,
                SiteCapability.AUTHORS,
                SiteCapability.COMMENTS,
                SiteCapability.RELATED,
                SiteCapability.AUTH,
                SiteCapability.STREAM_QUALITIES,
                SiteCapability.NATIVE_VIDEO_DOWNLOADS,
                SiteCapability.DUAL_MEDIA,
                SiteCapability.LISTING_TAGS,
            ),
            feedSorts = listOf(
                FeedSort.RELEVANCE,
                FeedSort.NEWEST,
                FeedSort.TRENDING,
                FeedSort.POPULAR,
                FeedSort.VIEWS,
                FeedSort.LIKES,
            ),
            sections = listOf(
                SiteSectionSpec(
                    "trending", "趋势榜", "看看最近受到关注的作品",
                    defaultSort = FeedSort.TRENDING, mediaKind = MediaKind.VIDEO, groupTitle = VIDEO_GROUP,
                ),
                SiteSectionSpec("latest", "最新上传", defaultSort = FeedSort.NEWEST, mediaKind = MediaKind.VIDEO, groupTitle = VIDEO_GROUP),
                SiteSectionSpec(
                    "images", "最新图库", "图片与图集，使用独立图库接口",
                    defaultSort = FeedSort.NEWEST, mediaKind = MediaKind.PHOTO, groupTitle = GALLERY_GROUP,
                ),
                SiteSectionSpec("image-likes", "图库点赞榜", defaultSort = FeedSort.LIKES, mediaKind = MediaKind.PHOTO, groupTitle = GALLERY_GROUP),
                SiteSectionSpec("popular", "热门榜", defaultSort = FeedSort.POPULAR, mediaKind = MediaKind.VIDEO, groupTitle = VIDEO_GROUP),
                SiteSectionSpec("liked", "点赞榜", defaultSort = FeedSort.LIKES, mediaKind = MediaKind.VIDEO, groupTitle = VIDEO_GROUP),
                SiteSectionSpec("views", "播放榜", defaultSort = FeedSort.VIEWS, mediaKind = MediaKind.VIDEO, groupTitle = VIDEO_GROUP),
                SiteSectionSpec(
                    "subscriptions", "关注动态", "已关注作者的最新作品",
                    defaultSort = FeedSort.NEWEST, mediaKind = MediaKind.VIDEO, requiresAuth = true,
                    groupTitle = FOLLOWING_GROUP, accountList = SiteAccountList.SUBSCRIPTIONS,
                ),
                SiteSectionSpec(
                    "subscriptions-images", "关注图库", "已关注作者的最新图库",
                    defaultSort = FeedSort.NEWEST, mediaKind = MediaKind.PHOTO, requiresAuth = true,
                    groupTitle = FOLLOWING_GROUP, accountList = SiteAccountList.SUBSCRIPTIONS,
                ),
                accountSection("favorites", "我喜欢的视频", SiteAccountList.LIKES, MediaKind.VIDEO),
                accountSection("favorites-images", "我喜欢的图库", SiteAccountList.LIKES, MediaKind.PHOTO),
            ),
            searchScopes = listOf(
                SearchScope.ALL,
                SearchScope.TAG,
                SearchScope.AUTHOR,
            ),
            supportedFilters = setOf(
                AdvancedFilterField.INCLUDE_TAGS,
                AdvancedFilterField.DURATION,
                AdvancedFilterField.YEAR,
                AdvancedFilterField.MONTH,
            ),
            networkProfile = SiteNetworkProfile(
                userAgent = SiteNetworkProfile.DEFAULT_MOBILE_UA,
                referer = "$BASE_URL/",
                mediaReferer = "$BASE_URL/",
                apiBase = API_BASE,
                apiHosts = API_HOSTS,
                mediaDomains = setOf("iwara.tv"),
            ),
            featuredSectionIds = listOf("latest", "images", "trending", "subscriptions", "subscriptions-images"),
        )

        fun isUserId(value: String): Boolean = IwaraPayloadParser.isUserId(value)

        fun isGalleryRequest(request: FeedRequest): Boolean = IwaraFeed.isGalleryRequest(request)

        fun resolveFeedUrl(request: FeedRequest, apiBase: String = API_BASE): String = IwaraFeed.resolveFeedUrl(request, apiBase)

        fun extractVideoId(url: String): String? = IwaraLinkResolver.extractMediaId(url, "video")

        fun extractImageId(url: String): String? = IwaraLinkResolver.extractMediaId(url, "image")

        fun buildSignatureHeaders(fileUrl: String, salt: String = DEFAULT_SALT): Map<String, String> =
            IwaraVideoSource.buildSignatureHeaders(fileUrl, salt)

        fun sha1Hex(input: String): String = IwaraVideoSource.sha1Hex(input)

        fun hasSourceStream(sources: JsonArray): Boolean = IwaraVideoSource.hasSourceStream(sources)

        fun extractMainScriptPath(html: String): String? = IwaraPayloadParser.extractMainScriptPath(html)

        fun extractSaltFromScript(script: String): String? = IwaraPayloadParser.extractSaltFromScript(script)

        fun parseVideoFeed(data: JsonElement, request: FeedRequest, fromCache: Boolean = false): FeedPage =
            IwaraFeed.parseVideoFeed(data, request, fromCache)

        fun parseImageFeed(data: JsonElement, request: FeedRequest, fromCache: Boolean = false): FeedPage =
            IwaraFeed.parseImageFeed(data, request, fromCache)

        fun parseVideoItem(obj: JsonObject): MediaItem? = IwaraPayloadParser.parseVideoItem(obj)

        fun parseImageItem(obj: JsonObject): MediaItem? = IwaraPayloadParser.parseImageItem(obj)

        fun parseVideoDetail(
            metadata: JsonObject,
            sources: JsonArray,
            related: JsonArray = JsonArray(emptyList()),
            comments: JsonArray = JsonArray(emptyList()),
        ): VideoDetail = IwaraDetailParser.parseVideoDetail(metadata, sources, related, comments)

        fun parseGalleryFiles(data: JsonObject): Pair<List<GalleryPage>, Int> = IwaraDetailParser.parseGalleryFiles(data)

        fun parseGalleryDetail(
            data: JsonObject,
            related: JsonArray = JsonArray(emptyList()),
            comments: JsonArray = JsonArray(emptyList()),
        ): GalleryDetail = IwaraDetailParser.parseGalleryDetail(data, related, comments)
    }
}
