package com.raven.app.sites.video

import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.HomeFeed
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.VideoSource
import com.raven.app.core.sitespi.appendPageQuery
import com.raven.app.core.sitespi.numberedFeedPage
import org.jsoup.nodes.Document

class JavMenuSitePlugin(private val http: HttpClientAdapter) :
    SitePlugin, FeedSource, SearchSource, VideoSource, LinkResolver {
    override val descriptor = DESCRIPTOR
    override val feedSource: FeedSource = this
    override val videoSource: VideoSource = this
    override val searchSource: SearchSource = this
    override val linkResolver: LinkResolver = this

    override suspend fun loadHome(language: ComicLanguage): HomeFeed {
        val request = FeedRequest(id, section = DEFAULT_SECTION, language = language)
        return VideoSiteSupport.buildHomeFeed(id, SECTIONS.getValue(DEFAULT_SECTION), loadFeed(request), request)
    }

    override suspend fun loadFeed(request: FeedRequest): FeedPage {
        val url = feedUrl(request) ?: throw SiteException.Unsupported("JavMenu 列表路由不可用", id)
        val (document, fromCache) = fetchPage(url)
        val title = request.query?.trim()?.takeIf(String::isNotEmpty)
            ?: SECTIONS[request.section ?: DEFAULT_SECTION]
        val items = JavMenuParser.feed(document).map { item ->
            if (title == null || !request.query.isNullOrBlank()) item
            else item.copy(extra = item.extra + ("sectionTitle" to title))
        }
        return numberedFeedPage(items, request.page, JavMenuParser.lastPage(document), title, fromCache)
    }

    override fun supportedSorts(request: FeedRequest): List<FeedSort> = DESCRIPTOR.feedSorts

    override suspend fun search(request: FeedRequest): FeedPage =
        if (request.query.isNullOrBlank()) FeedPage(items = emptyList()) else loadFeed(request)

    override suspend fun loadVideoDetail(url: String): VideoDetail {
        val link = JavMenuParser.videoLink(url)
            ?: throw SiteException.ParseError("无法识别 JavMenu 作品地址", id)
        val (document, _) = fetchPage(link.canonicalUrl, allowCache = false)
        return JavMenuParser.detail(document, link)
    }

    override fun canHandle(url: String): Boolean = resolve(url) != null

    override fun canonicalize(url: String): String? = when (val link = resolve(url)) {
        is ResolvedLink.Video -> link.canonicalUrl
        is ResolvedLink.Feed -> feedUrl(link.request)
        else -> null
    }

    override fun resolve(url: String): ResolvedLink? {
        JavMenuParser.videoLink(url)?.let { return it }
        val uri = JavMenuParser.siteUri(url) ?: return null
        val path = JavMenuParser.sitePath(uri)
        val page = VideoSiteSupport.queryParam(uri, "page")?.toIntOrNull()?.coerceAtLeast(1) ?: 1
        if (path == SEARCH) {
            val query = VideoSiteSupport.queryParam(uri, "wd")?.trim()?.takeIf(String::isNotEmpty) ?: return null
            return ResolvedLink.Feed(FeedRequest(id, page = page, query = query))
        }
        val section = SECTIONS.keys.firstOrNull { path == "/$it/filter" }
            ?: DEFAULT_SECTION.takeIf { path.isEmpty() }
            ?: return null
        return ResolvedLink.Feed(FeedRequest(id, section = section, page = page))
    }

    private fun feedUrl(request: FeedRequest): String? {
        val query = request.query?.trim().orEmpty()
        val section = request.section ?: DEFAULT_SECTION
        val endpoint = when {
            query.isNotEmpty() -> "$SEARCH?wd=${HtmlUrlCleaner.encodeQueryParam(query)}"
            section in SECTIONS -> "/$section/filter"
            else -> return null
        }
        return appendPageQuery(JavMenuParser.BASE_URL + endpoint, request.page)
    }

    private suspend fun fetchPage(url: String, allowCache: Boolean = true): Pair<Document, Boolean> =
        http.fetchVideoDocument(
            descriptor, url, allowCache, JavMenuParser::recognizesPage,
            acceptsUrl = { JavMenuParser.siteUri(it) != null }, allowCookies = false,
        )

    companion object {
        private const val DEFAULT_SECTION = "censored"
        private const val SEARCH = "/search"
        private val SECTIONS = linkedMapOf("censored" to "有码", "uncensored" to "无码", "western" to "欧美", "fc2" to "FC2")

        val DESCRIPTOR = SiteDescriptor(
            id = SiteId.JAVMENU,
            displayName = "JavMenu",
            primaryKind = MediaKind.VIDEO,
            defaultHost = JavMenuParser.HOST,
            capabilities = setOf(SiteCapability.FEED, SiteCapability.EXPLORE, SiteCapability.SEARCH, SiteCapability.CHALLENGE_VERIFICATION),
            feedSorts = listOf(FeedSort.DEFAULT),
            sections = SECTIONS.map { (key, title) ->
                SiteSectionSpec(key, title, defaultSort = FeedSort.DEFAULT, mediaKind = MediaKind.VIDEO, groupTitle = "分区")
            },
            // Keep the verification session on JavMenu. Tagged playback requests use its media referer.
            networkProfile = SiteNetworkProfile(
                referer = "${JavMenuParser.BASE_URL}/",
                mediaReferer = "${JavMenuParser.BASE_URL}/",
                mediaDomains = JavMenuParser.coverHosts + JavMenuParser.CURRENT_MEDIA_HOST,
                useBrowserChallengeHtml = true,
            ),
        )
    }
}
