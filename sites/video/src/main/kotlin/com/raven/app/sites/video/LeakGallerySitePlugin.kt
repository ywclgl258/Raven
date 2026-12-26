package com.raven.app.sites.video

import com.raven.app.core.common.SearchQueryProfile
import com.raven.app.core.common.SearchScriptHint
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.DirectoryEntry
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
import com.raven.app.core.sitespi.DirectorySource
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.LruCache
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.SitePageParser
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.VideoSource
import com.raven.app.core.sitespi.filterDirectory
import com.raven.app.core.sitespi.numberedFeedPage

class LeakGallerySitePlugin(private val http: HttpClientAdapter) :
    SitePlugin, FeedSource, SearchSource, VideoSource, LinkResolver, DirectorySource {
    override val descriptor = DESCRIPTOR
    override val searchQueryProfile = SearchQueryProfile(enabled = true, scriptHint = SearchScriptHint.ENGLISH_DOMINANT)
    override val feedSource: FeedSource = this
    override val searchSource: SearchSource = this
    override val videoSource: VideoSource = this
    override val linkResolver: LinkResolver = this
    override val directorySource: DirectorySource = this
    override val supportedScopes: Set<SearchScope> = DESCRIPTOR.searchScopes.toSet()

    private val publicCards = LruCache<String, LeakGalleryParser.PublicCard>(maxEntries = 128, ttlMs = 300_000L)

    override fun loadedOnly(section: String) = section == TAGS.id
    override fun directorySections() = listOf(TAGS)

    override suspend fun loadDirectory(section: String, page: Int, query: String?): List<DirectoryEntry> {
        if (section != TAGS.id || page > 1) return emptyList()
        val source = http.fetchVideoPage(
            descriptor, TAGS_URL, true, LeakGalleryParser::recognizesPage,
            acceptsUrl = { LeakGalleryParser.siteUri(it)?.rawPath == "/tags" },
            allowCookies = false,
        )
        val rows = source.directoryCards(18, descriptor) { href, title, image, count ->
            val url = VideoSiteSupport.resolveAbsolute(LeakGalleryParser.BASE_URL, href)
            val request = (resolve(url) as? ResolvedLink.Feed)?.request ?: return@directoryCards null
            val slug = request.query?.takeIf { request.scope == SearchScope.TAG && '/' !in it && it != "." && it != ".." }
                ?: return@directoryCards null
            DirectoryEntry(
                id, slug, title, feedUrl(request) ?: return@directoryCards null, SearchScope.TAG,
                coverUrl = LeakGalleryParser.cdnUrl(image, source.location), itemCount = count,
            )
        }
        if (rows.isEmpty()) throw SiteException.ParseError("LeakGallery 未识别标签目录", id)
        return rows.filterDirectory(query)
    }

    override suspend fun loadHome(language: ComicLanguage): HomeFeed {
        val request = FeedRequest(id, section = HOME.id, language = language)
        return VideoSiteSupport.buildHomeFeed(id, HOME.title, loadFeed(request), request)
    }

    override suspend fun loadFeed(request: FeedRequest): FeedPage {
        val url = feedUrl(request) ?: throw SiteException.Unsupported("LeakGallery 列表路由不可用", id)
        val title = request.query?.trim()?.takeIf(String::isNotEmpty)?.let {
            val scope = if (request.scope == SearchScope.TAG) "标签" else "关键词"
            "$scope · $it · 当前公开结果"
        } ?: "${HOME.title} · 当前公开结果"
        // The public HTML only exposes the first batch. Additional batches have no stable page links.
        if (request.page > 1) return FeedPage(items = emptyList(), totalPages = 1, title = title)
        val query = request.query?.trim().orEmpty()
        val page = try {
            fetchPage(url)
        } catch (notFound: SiteException.NotFound) {
            if (query.isEmpty()) throw notFound
            if (request.scope == SearchScope.TAG) return loadFeed(request.copy(scope = SearchScope.ALL))
            return FeedPage(items = emptyList(), totalPages = 1, title = title)
        }
        val cards = LeakGalleryParser.feed(page)
        cards.forEach { publicCards.put(it.item.url, it) }
        return numberedFeedPage(cards.map { it.item }, 1, 1, title, page.fromCache)
    }

    override fun supportedSorts(request: FeedRequest): List<FeedSort> = DESCRIPTOR.feedSorts

    override suspend fun search(request: FeedRequest): FeedPage =
        if (request.query.isNullOrBlank()) FeedPage(items = emptyList()) else loadFeed(request)

    override suspend fun loadVideoDetail(url: String): VideoDetail {
        val link = LeakGalleryParser.videoLink(url)
            ?: throw SiteException.ParseError("无法识别 LeakGallery 作品地址", id)
        val page = try {
            fetchPage(link.canonicalUrl, allowCache = false, parser = LeakGalleryParser.detailParser(link.id))
        } catch (denied: SiteException.Forbidden) {
            if (!denied.isChallenge) throw denied
            return publicDetail(link, denied)
        }
        return LeakGalleryParser.detail(page, link)
    }

    private suspend fun publicDetail(link: ResolvedLink.Video, denied: SiteException.Forbidden): VideoDetail {
        // A deep link or a newly started worker might have no prior feed. Only use an exact public listing.
        val card = publicCards.get(link.canonicalUrl) ?: try {
            val home = fetchPage("${LeakGalleryParser.BASE_URL}/", allowCache = false)
            LeakGalleryParser.feed(home).singleOrNull { it.item.url == link.canonicalUrl }
        } catch (error: SiteException) {
            if (error is SiteException.Cancelled) throw error
            if (error !== denied) denied.addSuppressed(error)
            throw denied
        }
        return card?.detail() ?: throw denied
    }

    override fun canHandle(url: String): Boolean = resolve(url) != null

    override fun canonicalize(url: String): String? = when (val link = resolve(url)) {
        is ResolvedLink.Video -> link.canonicalUrl
        is ResolvedLink.Directory -> link.canonicalUrl
        is ResolvedLink.Feed -> feedUrl(link.request)
        else -> null
    }

    override fun resolve(url: String): ResolvedLink? {
        val uri = LeakGalleryParser.siteUri(url) ?: return null
        val segments = HtmlUrlCleaner.decodePathSegments(uri.rawPath)
        if (segments.isEmpty()) return ResolvedLink.Feed(FeedRequest(id, section = HOME.id))
        if (segments.singleOrNull() == "tags") return ResolvedLink.Directory(id, TAGS.id, TAGS_URL)
        if (segments.size != 2) return null
        val scope = SCOPES_BY_PATH[segments.first()]
        if (scope == null) return LeakGalleryParser.videoLink(url)
        val query = segments.last().takeIf { it.isNotBlank() } ?: return null
        return ResolvedLink.Feed(FeedRequest(id, query = query, scope = scope))
    }

    private suspend fun fetchPage(
        url: String, allowCache: Boolean = true, parser: SitePageParser = LeakGalleryParser.feedParser,
    ): VideoHtmlPage =
        http.fetchVideoPage(
            descriptor, url, allowCache, LeakGalleryParser::recognizesPage,
            acceptsUrl = { LeakGalleryParser.siteUri(it) != null }, allowCookies = false, parser = parser,
        )

    private fun feedUrl(request: FeedRequest): String? {
        VideoFeedRoute.LeakGallery.url(request, LeakGalleryParser.BASE_URL)?.let { return it }
        val query = request.query?.trim().orEmpty()
        if (query.isEmpty()) return "${LeakGalleryParser.BASE_URL}/".takeIf { request.scope == SearchScope.ALL }
        val path = SCOPES_BY_PATH.entries.firstOrNull { it.value == request.scope }?.key ?: return null
        val slug = if (request.scope == SearchScope.TAG) query.replace(whitespaceRegex, "-") else query
        return "${LeakGalleryParser.BASE_URL}/$path/${HtmlUrlCleaner.encodePathSegment(slug)}"
    }

    companion object {
        private val whitespaceRegex = Regex("\\s+")
        private val SCOPES_BY_PATH = mapOf("search" to SearchScope.ALL, "tag" to SearchScope.TAG)
        private val HOME = SiteSectionSpec("home", "首页视频", defaultSort = FeedSort.DEFAULT, mediaKind = MediaKind.VIDEO)

        private const val TAGS_URL = "${LeakGalleryParser.BASE_URL}/tags"
        private val TAGS = SiteSectionSpec("tags", "标签索引", isDirectory = true)

        val DESCRIPTOR = SiteDescriptor(
            id = SiteId.LEAKGALLERY,
            displayName = "LeakGallery",
            primaryKind = MediaKind.VIDEO,
            defaultHost = LeakGalleryParser.HOST,
            capabilities = setOf(
                SiteCapability.FEED, SiteCapability.EXPLORE, SiteCapability.SEARCH,
                SiteCapability.DIRECTORY, SiteCapability.TAGS, SiteCapability.RELATED,
            ),
            feedSorts = listOf(FeedSort.DEFAULT),
            sections = listOf(HOME, TAGS),
            searchScopes = SCOPES_BY_PATH.values.toList(),
            networkProfile = SiteNetworkProfile(mediaDomains = setOf(LeakGalleryParser.CDN_HOST)),
        )
    }
}
