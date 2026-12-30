package com.raven.app.sites.video

import com.raven.app.core.common.SearchQueryProfile
import com.raven.app.core.common.SearchScriptHint
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.DirectoryEntry
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.HomeFeed
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.model.TagRef
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.sitespi.DirectorySource
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.SitePageParser
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.VideoSource
import com.raven.app.core.sitespi.appendPageQuery
import com.raven.app.core.sitespi.filterDirectory
import com.raven.app.core.sitespi.numberedFeedPage
import java.util.Locale

class JavMenuSitePlugin(private val http: HttpClientAdapter) :
    SitePlugin, FeedSource, SearchSource, VideoSource, LinkResolver, DirectorySource {
    override val descriptor = DESCRIPTOR
    override val searchQueryProfile = SearchQueryProfile(enabled = true, scriptHint = SearchScriptHint.ZH_HANT)
    override val feedSource: FeedSource = this
    override val videoSource: VideoSource = this
    override val searchSource: SearchSource = this
    override val linkResolver: LinkResolver = this
    override val directorySource: DirectorySource = this
    override fun filterLoadedPages(section: String) = true
    override fun directorySections() = descriptor.sections.filter { it.isDirectory }

    override suspend fun loadDirectory(section: String, page: Int, query: String?): List<DirectoryEntry> {
        val folder = directories[section] ?: throw SiteException.Unsupported("未知的 JavMenu 目录", id)
        val url = appendPageQuery(JavMenuParser.BASE_URL + folder.path, page)
        val source = try {
            fetchHtmlPage(url, parser = JavMenuParser.directoryParser)
        } catch (e: SiteException.NotFound) {
            if (page <= 1) throw e
            return emptyList()
        }
        val actual = resolve(source.location)
        if (actual != resolve(url)) {
            if (page > 1 && resolvedPage(actual)?.let { it < page } == true) return emptyList()
            throw SiteException.ParseError("JavMenu 目录跳转到了其他页面", id)
        }
        val entries = JavMenuParser.nativeDirectory(source, folder.targetPrefix)
        if (entries == null) throw SiteException.ParseError("未识别 JavMenu 目录条目", id)
        if (entries.isEmpty()) {
            if (page > 1) return emptyList()
            throw SiteException.ParseError("未识别 JavMenu 目录条目", id)
        }
        return entries.filterDirectory(query)
    }

    override suspend fun loadHome(language: ComicLanguage): HomeFeed {
        val request = FeedRequest(id, section = DEFAULT_SECTION, language = language)
        return VideoSiteSupport.buildHomeFeed(id, feeds.getValue(DEFAULT_SECTION).title, loadFeed(request), request)
    }

    override suspend fun loadFeed(request: FeedRequest): FeedPage {
        val url = feedUrl(request) ?: throw SiteException.Unsupported("JavMenu 列表路由不可用", id)
        val page = fetchHtmlPage(url, parser = VideoBrowse.JavMenu.listingParser.takeIf { request.query.isNullOrBlank() })
        val fromCache = page.fromCache
        val query = request.query?.trim().orEmpty()
        val expected = resolve(url)
        val actual = resolve(page.location)
        if (actual != expected) {
            val normalizedRedirect = query.isNotEmpty() &&
                expected is ResolvedLink.Feed && actual is ResolvedLink.Feed &&
                expected.request.page == actual.request.page &&
                normalizeQuery(expected.request.query) == normalizeQuery(actual.request.query)
            if (!normalizedRedirect) {
                if (query.isNotEmpty() && expected is ResolvedLink.Feed && actual is ResolvedLink.Video) {
                    return searchRedirectPage(page, actual, request)
                }
                throw SiteException.ParseError("JavMenu 返回的列表不匹配", id)
            }
        }
        val title = request.query?.trim()?.takeIf(String::isNotEmpty)
            ?: feeds[request.section ?: DEFAULT_SECTION]?.title
        val native = JavMenuParser.browse(page)
            ?: page.emptyListing(menu = true)
            ?: throw SiteException.ParseError("JavMenu 未返回可识别的视频列表", id)
        val items = native.items.map { item ->
            if (title == null || !request.query.isNullOrBlank()) item
            else item.copy(extra = item.extra + ("sectionTitle" to title))
        }
        val last = JavMenuParser.lastPage(page.location, native.links)
        return numberedFeedPage(items, request.page, last, title, fromCache)
    }

    override fun supportedSorts(request: FeedRequest): List<FeedSort> = DESCRIPTOR.feedSorts

    override suspend fun search(request: FeedRequest): FeedPage =
        if (request.query.isNullOrBlank()) FeedPage(items = emptyList()) else loadFeed(request)

    override suspend fun loadVideoDetail(url: String): VideoDetail {
        val link = JavMenuParser.videoLink(url)
            ?: throw SiteException.ParseError("无法识别 JavMenu 作品地址", id)
        val page = fetchHtmlPage(link.canonicalUrl, allowCache = false, parser = VideoBrowse.JavMenu.detailParser)
        val fields = JavMenuParser.nativeFields(page)
            ?: throw SiteException.ParseError("JavMenu 详情缺少可验证的作品信息", id)
        val baseUrl = page.baseUrl
        val detail = JavMenuParser.detail(page.location, link, fields, baseUrl)
        val tags = requireNotNull(fields.menu).codes.mapNotNull { (raw, label) ->
            val href = VideoSiteSupport.resolveAbsolute(baseUrl, raw)
            val request = (resolve(href) as? ResolvedLink.Feed)?.request ?: return@mapNotNull null
            val code = request.category?.takeIf { request.section == "code" } ?: return@mapNotNull null
            TagRef(code, label.ifBlank { code }, "系列", feedUrl(request) ?: return@mapNotNull null)
        }.distinctBy { it.slug }
        return detail.copy(tags = tags, item = detail.item.copy(tags = tags))
    }

    override fun canHandle(url: String): Boolean = resolve(url) != null

    override fun canonicalize(url: String): String? = when (val link = resolve(url)) {
        is ResolvedLink.Video -> link.canonicalUrl
        is ResolvedLink.Feed -> feedUrl(link.request)
        is ResolvedLink.Directory -> link.canonicalUrl
        else -> null
    }

    override fun resolve(url: String): ResolvedLink? {
        JavMenuParser.videoLink(url)?.let { return it }
        val uri = JavMenuParser.siteUri(url) ?: return null
        val path = JavMenuParser.sitePath(uri)
        val page = (VideoSiteSupport.queryParam(uri, "page") ?: "1").toIntOrNull()?.takeIf { it > 0 } ?: return null
        if (path == SEARCH) {
            val query = VideoSiteSupport.queryParam(uri, "wd")?.trim()?.takeIf(String::isNotEmpty) ?: return null
            return ResolvedLink.Feed(FeedRequest(id, page = page, query = query))
        }
        directories.entries.find { it.value.path == path }?.let { (section, _) ->
            return ResolvedLink.Directory(id, section, appendPageQuery(JavMenuParser.BASE_URL + path, page))
        }
        prefixes.entries.find { path.startsWith(it.value) }?.let { (section, prefix) ->
            val key = path.removePrefix(prefix).takeIf(JavMenuParser.archiveKey::matches) ?: return null
            return ResolvedLink.Feed(FeedRequest(id, section = section, category = key, page = page))
        }
        val section = feeds.entries.find { it.value.path == path }?.key
            ?: DEFAULT_SECTION.takeIf { path.isEmpty() }
            ?: return null
        return ResolvedLink.Feed(FeedRequest(id, section = section, page = page))
    }

    private fun feedUrl(request: FeedRequest): String? {
        val query = request.query?.trim().orEmpty()
        val section = request.section ?: DEFAULT_SECTION
        val prefix = prefixes[section]
        VideoFeedRoute.JavMenu.url(request, JavMenuParser.BASE_URL) {
            text(prefix.orEmpty())
            text(feeds[section]?.path.orEmpty())
        }?.let { return it }
        val endpoint = when {
            query.isNotBlank() -> "$SEARCH?wd=${HtmlUrlCleaner.encodeQueryParam(query)}"
            prefix != null -> prefix + (request.category?.takeIf(JavMenuParser.archiveKey::matches) ?: return null)
            else -> feeds[section]?.path ?: return null
        }
        return appendPageQuery(JavMenuParser.BASE_URL + endpoint, request.page)
    }

    private suspend fun fetchHtmlPage(
        url: String, allowCache: Boolean = true, parser: SitePageParser?,
    ): VideoHtmlPage =
        http.fetchVideoPage(
            descriptor, url, allowCache, JavMenuParser::recognizesPage,
            acceptsUrl = { JavMenuParser.siteUri(it) != null }, allowCookies = false, parser = parser,
        )

    private fun resolvedPage(link: ResolvedLink?): Int? = when (link) {
        is ResolvedLink.Feed -> link.request.page
        is ResolvedLink.Directory -> JavMenuParser.siteUri(link.canonicalUrl)
            ?.let { VideoSiteSupport.queryParam(it, "page")?.toIntOrNull() ?: 1 }
        else -> null
    }

    private fun searchRedirectPage(
        page: VideoHtmlPage,
        link: ResolvedLink.Video,
        request: FeedRequest,
    ): FeedPage {
        val preview = page.snippet(16) {
            text() to JavMenuParser.coverUrl(page.baseUrl, text(), text())
        }
        if (preview == null) throw SiteException.ParseError("JavMenu 详情缺少可验证的作品信息", id)
        val (title, cover) = preview
        val item = MediaItem(
            siteId = id, id = link.id, url = link.canonicalUrl, kind = MediaKind.VIDEO,
            title = title.ifBlank { link.id }, coverUrl = cover,
        )
        return numberedFeedPage(listOf(item), request.page, null, request.query?.trim(), page.fromCache)
    }

    private fun normalizeQuery(raw: String?): String =
        raw.orEmpty().trim().replace(whitespaceRegex, " ").lowercase(Locale.ROOT)

    companion object {
        private val whitespaceRegex = Regex("\\s+")
        private const val DEFAULT_SECTION = "online_censored"
        private const val SEARCH = "/search"
        private val SECTIONS = linkedMapOf("censored" to "有码", "uncensored" to "无码", "western" to "欧美", "fc2" to "FC2")

        private data class Channel(val title: String, val path: String, val targetPrefix: String = "")

        private val periods = mapOf("day" to "日榜", "week" to "周榜", "month" to "月榜")
        private val online = SECTIONS.entries.associate { (key, title) ->
            "online_$key" to Channel("$title · 在线看", "/$key/online")
        } + mapOf(
            "chinese" to Channel("华语", "/chinese"),
            "hanime" to Channel("动画", "/hanime"),
            "ai-short-dramas" to Channel("AI 短剧", "/ai-short-dramas"),
        )
        private val feeds = online + SECTIONS.mapValues { (key, title) -> Channel(title, "/$key/filter") } +
            SECTIONS.flatMap { (group, label) ->
                periods.map { (period, title) ->
                    "rank_${group}_$period" to Channel("$label · $title", "/rank/$group/$period")
                }
            }.toMap()
        private val directories = SECTIONS.filterKeys { it != "fc2" }.flatMap { (key, title) ->
            listOf(
                "actors_$key" to Channel("$title · 演员榜", "/rank/$key/actress", "/actor/"),
                "series_$key" to Channel("$title · 系列", "/series/$key", "/$key/series/"),
            )
        }.toMap()
        private val prefixes = directories.filterKeys { it.startsWith("series_") }
            .mapKeys { "works_${it.key}" }.mapValues { it.value.targetPrefix } +
            mapOf("actor" to "/actor/", "code" to "/code/")

        val DESCRIPTOR = SiteDescriptor(
            id = SiteId.JAVMENU,
            displayName = "JavMenu",
            primaryKind = MediaKind.VIDEO,
            defaultHost = JavMenuParser.HOST,
            capabilities = setOf(
                SiteCapability.FEED, SiteCapability.EXPLORE, SiteCapability.SEARCH, SiteCapability.CHALLENGE_VERIFICATION,
                SiteCapability.DIRECTORY, SiteCapability.TAGS, SiteCapability.RELATED,
            ),
            feedSorts = listOf(FeedSort.DEFAULT),
            sections = (feeds + directories).map { (key, channel) ->
                val group = when (key) {
                    in online -> "在线看"
                    in SECTIONS -> "分区"
                    in directories -> "目录"
                    else -> "排行榜"
                }
                SiteSectionSpec(
                    key, channel.title,
                    subtitle = if (key in SECTIONS) "含仅提供作品资料的条目" else "",
                    defaultSort = FeedSort.DEFAULT, mediaKind = MediaKind.VIDEO,
                    groupTitle = group, isDirectory = key in directories,
                )
            },
            // Keep the verification session on JavMenu. Tagged playback requests use its media referer.
            networkProfile = SiteNetworkProfile(
                referer = "${JavMenuParser.BASE_URL}/",
                mediaReferer = "${JavMenuParser.BASE_URL}/",
                mediaDomains = JavMenuParser.coverHosts + JavMenuParser.playerHosts + JavMenuParser.LEGACY_CDN_DOMAIN,
                useBrowserChallengeHtml = true,
            ),
        )
    }
}
