package com.raven.app.sites.video

import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.HomeFeed
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SearchScope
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
import com.raven.app.core.sitespi.numberedFeedPage
import org.jsoup.Jsoup
import org.jsoup.nodes.Document

class LeakGallerySitePlugin(private val http: HttpClientAdapter) :
    SitePlugin, FeedSource, SearchSource, VideoSource, LinkResolver {
    override val descriptor = DESCRIPTOR
    override val feedSource: FeedSource = this
    override val searchSource: SearchSource = this
    override val videoSource: VideoSource = this
    override val linkResolver: LinkResolver = this
    override val supportedScopes: Set<SearchScope> = DESCRIPTOR.searchScopes.toSet()

    override suspend fun loadHome(language: ComicLanguage): HomeFeed {
        val request = FeedRequest(id, section = HOME.id, language = language)
        return VideoSiteSupport.buildHomeFeed(id, HOME.title, loadFeed(request), request)
    }

    override suspend fun loadFeed(request: FeedRequest): FeedPage {
        val url = feedUrl(request) ?: throw SiteException.Unsupported("LeakGallery 列表路由不可用", id)
        val title = request.query?.trim()?.takeIf { it.isNotEmpty() } ?: HOME.title
        // The public HTML only exposes the first batch. Additional batches have no stable page links.
        if (request.page > 1) return FeedPage(items = emptyList(), totalPages = 1, title = title)
        val (document, fromCache) = fetchPage(url)
        return numberedFeedPage(LeakGalleryParser.feed(document), 1, 1, title, fromCache)
    }

    override fun supportedSorts(request: FeedRequest): List<FeedSort> = DESCRIPTOR.feedSorts

    override suspend fun search(request: FeedRequest): FeedPage =
        if (request.query.isNullOrBlank()) FeedPage(items = emptyList()) else loadFeed(request)

    override suspend fun loadVideoDetail(url: String): VideoDetail {
        val link = LeakGalleryParser.videoLink(url)
            ?: throw SiteException.ParseError("无法识别 LeakGallery 作品地址", id)
        val (document, _) = fetchPage(link.canonicalUrl, allowCache = false)
        return LeakGalleryParser.detail(document, link)
    }

    override fun canHandle(url: String): Boolean = resolve(url) != null

    override fun canonicalize(url: String): String? = when (val link = resolve(url)) {
        is ResolvedLink.Video -> link.canonicalUrl
        is ResolvedLink.Feed -> feedUrl(link.request)
        else -> null
    }

    override fun resolve(url: String): ResolvedLink? {
        val uri = LeakGalleryParser.siteUri(url) ?: return null
        val segments = HtmlUrlCleaner.decodePathSegments(uri.rawPath)
        if (segments.isEmpty()) return ResolvedLink.Feed(FeedRequest(id, section = HOME.id))
        if (segments.size != 2) return null
        val scope = SCOPES_BY_PATH[segments.first()]
        if (scope == null) return LeakGalleryParser.videoLink(url)
        val query = segments.last().takeIf { it.isNotBlank() } ?: return null
        return ResolvedLink.Feed(FeedRequest(id, query = query, scope = scope))
    }

    private suspend fun fetchPage(url: String, allowCache: Boolean = true): Pair<Document, Boolean> {
        val (response, html) = VideoSiteSupport.fetchHtml(
            http, id, url, allowCache = allowCache, recognizesPage = LeakGalleryParser::recognizesPage,
        )
        val finalUrl = response.finalUrl.ifBlank { url }
        if (LeakGalleryParser.siteUri(finalUrl) == null) {
            throw SiteException.ParseError("LeakGallery 页面跳转到了站外", id)
        }
        return Jsoup.parse(html, finalUrl) to response.fromCache
    }

    private fun feedUrl(request: FeedRequest): String? {
        val query = request.query?.trim().orEmpty()
        if (query.isEmpty()) return "${LeakGalleryParser.BASE_URL}/".takeIf { request.scope == SearchScope.ALL }
        val path = SCOPES_BY_PATH.entries.firstOrNull { it.value == request.scope }?.key ?: return null
        return "${LeakGalleryParser.BASE_URL}/$path/${HtmlUrlCleaner.encodePathSegment(query)}"
    }

    companion object {
        private val SCOPES_BY_PATH = mapOf("search" to SearchScope.ALL, "tag" to SearchScope.TAG)
        private val HOME = SiteSectionSpec("home", "首页视频", defaultSort = FeedSort.DEFAULT, mediaKind = MediaKind.VIDEO)

        val DESCRIPTOR = SiteDescriptor(
            id = SiteId.LEAKGALLERY,
            displayName = "LeakGallery",
            primaryKind = MediaKind.VIDEO,
            defaultHost = LeakGalleryParser.HOST,
            capabilities = setOf(SiteCapability.FEED, SiteCapability.EXPLORE, SiteCapability.SEARCH, SiteCapability.TAGS, SiteCapability.RELATED),
            feedSorts = listOf(FeedSort.DEFAULT),
            sections = listOf(HOME),
            searchScopes = SCOPES_BY_PATH.values.toList(),
            networkProfile = SiteNetworkProfile(mediaDomains = setOf(LeakGalleryParser.CDN_HOST)),
        )
    }
}
