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
import com.raven.app.core.sitespi.AuthProvider
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteSessionStore
import com.raven.app.core.sitespi.VideoSource
import org.jsoup.nodes.Document

/**
 * Hanime1 (`hanime1.me`) — Laravel SSR anime/hentai video site.
 * All browse, genre, tag, brand, year/month, and search routes funnel through `/search?...`.
 */
class HanimeSitePlugin @JvmOverloads constructor(
    private val http: HttpClientAdapter,
    private val sessionStore: SiteSessionStore,
    private val rateLimitBackoffMs: Long = 1_000L,
) : SitePlugin {

    override val descriptor: SiteDescriptor = DESCRIPTOR

    override val feedSource: FeedSource =
        buildHanimeFeedSource(http, sessionStore, rateLimitBackoffMs, DESCRIPTOR)

    override val searchSource: SearchSource = buildHanimeSearchSource(DESCRIPTOR, feedSource)

    override val videoSource: VideoSource = buildHanimeVideoSource(http, rateLimitBackoffMs, DESCRIPTOR)

    override val authProvider: AuthProvider = HanimeAuthProvider(http, sessionStore)

    override val linkResolver: LinkResolver = buildHanimeLinkResolver(DESCRIPTOR)

    companion object {
        const val BASE_URL: String = "https://hanime1.me"

        val sortKeyMap: Map<String, String> = mapOf(
            "recent" to "最新上市",
            "upload" to "最新上傳",
            "today" to "本日排行",
            "week" to "本週排行",
            "month" to "本月排行",
            "popular" to "觀看次數",
            "liked" to "讚好比例",
            "longest" to "時長最長",
            "watching" to "他們在看",
        )

        val genreKeys: Set<String> = setOf(
            "裏番",
            "泡麵番",
            "Motion Anime",
            "3DCG",
            "2.5D",
            "2D動畫",
            "AI生成",
            "MMD",
            "Cosplay",
            "新番預告",
        )

        val SEARCH_SORTS: List<FeedSort> = listOf(
            FeedSort.RELEVANCE, FeedSort.NEWEST, FeedSort.VIEWS, FeedSort.VIEWS_TODAY,
            FeedSort.VIEWS_WEEK, FeedSort.VIEWS_MONTH, FeedSort.LIKES, FeedSort.POPULAR, FeedSort.DURATION,
        )

        val DESCRIPTOR: SiteDescriptor = SiteDescriptor(
            id = SiteId.HANIME1,
            displayName = "Hanime1",
            shortName = "Hanime1",
            primaryKind = MediaKind.VIDEO,
            defaultHost = "hanime1.me",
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
                SiteCapability.CHALLENGE_VERIFICATION,
            ),
            accessNote = "部分页面受 Cloudflare 安全验证保护，遇到验证提示时点击「打开安全验证」手动完成即可。",
            feedSorts = listOf(
                FeedSort.NEWEST, FeedSort.VIEWS, FeedSort.VIEWS_TODAY, FeedSort.VIEWS_WEEK,
                FeedSort.VIEWS_MONTH, FeedSort.LIKES, FeedSort.POPULAR, FeedSort.DURATION,
            ),
            sections = listOf(
                SiteSectionSpec("recent", "最新上市", "刚上架的作品", defaultSort = FeedSort.DEFAULT),
                SiteSectionSpec("upload", "最新上傳", defaultSort = FeedSort.NEWEST),
                SiteSectionSpec("today", "本日排行", defaultSort = FeedSort.POPULAR),
                SiteSectionSpec("week", "本週排行", defaultSort = FeedSort.POPULAR),
                SiteSectionSpec("month", "本月排行", defaultSort = FeedSort.POPULAR),
                SiteSectionSpec("popular", "觀看次數", defaultSort = FeedSort.VIEWS),
                SiteSectionSpec("liked", "讚好比例", defaultSort = FeedSort.LIKES),
                SiteSectionSpec("watching", "他們在看", defaultSort = FeedSort.POPULAR),
                // Native account surfaces (require sign-in), mirroring Han1meViewer's MyList types.
                SiteSectionSpec("my_likes", "我喜欢的影片", subtitle = "需登录 Hanime1 账号", requiresAuth = true),
                SiteSectionSpec("my_saves", "稍后再看", subtitle = "需登录 Hanime1 账号", requiresAuth = true),
                SiteSectionSpec("my_subscriptions", "我的订阅", subtitle = "需登录 Hanime1 账号", requiresAuth = true),
                SiteSectionSpec("裏番", "裏番", category = "裏番"),
                SiteSectionSpec("泡麵番", "泡麵番", category = "泡麵番"),
                SiteSectionSpec("Motion Anime", "Motion Anime", category = "Motion Anime"),
                SiteSectionSpec("3DCG", "3DCG", category = "3DCG"),
                SiteSectionSpec("2.5D", "2.5D", category = "2.5D"),
                SiteSectionSpec("2D動畫", "2D動畫", category = "2D動畫"),
                SiteSectionSpec("AI生成", "AI生成", category = "AI生成"),
                SiteSectionSpec("MMD", "MMD", category = "MMD"),
                SiteSectionSpec("Cosplay", "Cosplay", category = "Cosplay"),
                SiteSectionSpec("新番預告", "新番預告", category = "新番預告"),
            ),
            featuredSectionIds = listOf("recent", "today", "my_likes", "my_saves", "my_subscriptions"),
            searchScopes = listOf(
                SearchScope.ALL,
                SearchScope.TAG,
                SearchScope.AUTHOR,
            ),
            supportedFilters = setOf(
                AdvancedFilterField.INCLUDE_TAGS,
                AdvancedFilterField.CATEGORY,
                AdvancedFilterField.BRAND,
                AdvancedFilterField.YEAR,
                AdvancedFilterField.MONTH,
                AdvancedFilterField.DURATION,
                AdvancedFilterField.RATING,
            ),
            networkProfile = SiteNetworkProfile(
                userAgent = SiteNetworkProfile.DEFAULT_MOBILE_UA,
                referer = "$BASE_URL/",
                mediaReferer = "$BASE_URL/",
                useBrowserChallengeHtml = true,
            ),
        )

        fun videoId(url: String): String? = HanimeRoutes.videoId(url)

        fun resolveFeedUrl(
            request: FeedRequest,
            baseUrl: String = BASE_URL,
            accountUserId: String? = null,
        ): String = HanimeRoutes.resolveFeedUrl(request, baseUrl, accountUserId)

        /**
         * Hanime1 renders its signed-in header with an `/user/<uid>` link; that numeric id is what
         * the native `/user/<uid>/likes|saves|SL` sections need. Returns null on anonymous pages.
         */
        fun extractUserId(html: String): String? = HanimeRoutes.extractUserId(html)

        fun persistAccountUserId(store: SiteSessionStore, userId: String?) =
            HanimeRoutes.persistAccountUserId(store, userId)

        fun parseCards(doc: Document, baseUrl: String = BASE_URL): List<MediaItem> =
            HanimeParser.parseCards(doc, baseUrl)

        fun parseDetail(doc: Document, fallbackUrl: String, baseUrl: String = BASE_URL): VideoDetail =
            HanimeParser.parseDetail(doc, fallbackUrl, baseUrl)
    }
}
