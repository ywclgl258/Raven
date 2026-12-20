package com.raven.app.sites.gallery

import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.DirectoryEntry
import com.raven.app.core.model.ExternalPlayerLink
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.model.TagRef
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.sitespi.DirectorySource
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.VideoSource
import com.raven.app.core.sitespi.publicMediaUrl
import java.net.URI
import org.jsoup.nodes.Document

class PixiBBSitePlugin(http: HttpClientAdapter) : SitePlugin by PixiBBArchive(http)

private const val MODELS = "models"
private const val HUB = "hub.pixibb.com"
private val publishers = listOf("cosplay.pixibb.com", "sexy.pixibb.com", "www.pixieugirls.com")

internal object PixiBBRoutes : AlbumRoutes(
    SiteDescriptor(
        id = SiteId.PIXIBB, displayName = "PixiBB", primaryKind = MediaKind.PHOTO,
        supportedKinds = setOf(MediaKind.PHOTO, MediaKind.VIDEO),
        defaultHost = HUB, mirrorHosts = publishers,
        capabilities = setOf(
            SiteCapability.FEED, SiteCapability.EXPLORE, SiteCapability.SEARCH, SiteCapability.DUAL_MEDIA,
            SiteCapability.DIRECTORY, SiteCapability.AUTHORS, SiteCapability.TAGS, SiteCapability.RELATED,
        ),
        searchScopes = listOf(SearchScope.ALL, SearchScope.AUTHOR, SearchScope.TAG),
        sections = listOf(
            SiteSectionSpec("home", "首页"),
            SiteSectionSpec("albums", "写真", mediaKind = MediaKind.PHOTO),
            SiteSectionSpec("videos", "视频", mediaKind = MediaKind.VIDEO),
            SiteSectionSpec(MODELS, "模特目录", subtitle = "按模特的完整名称查找", isDirectory = true),
        ),
        networkProfile = SiteNetworkProfile(
            referer = "https://$HUB/",
            mediaReferer = "https://$HUB/",
            apiHosts = setOf("myvidplay.com"),
            mediaDomains = setOf("pixibb.com", "pixieugirls.com"),
        ),
    ),
    ".entry-content .wp-block-image img, .entry-content figure img, .entry-content p > img",
) {
    private val sections = descriptor.sections.filterNot { it.isDirectory }.map { it.id }
    private val archives = mapOf(SearchScope.AUTHOR to "model", SearchScope.TAG to "tag")
    private val excluded = sections + archives.values + listOf(MODELS, "page", "login", "register", "about", "contact", "feed", "wp-admin")
    private val player = Regex("""https://myvidplay\.com/e/[a-zA-Z0-9_-]+/?""")

    private fun pagePath(page: Int) = if (page > 1) "page/$page/" else ""

    fun directoryUrl(page: Int) = "${descriptor.baseUrl}/$MODELS/${pagePath(page)}"

    override fun feedUrl(request: FeedRequest): String? {
        val query = request.query?.trim().orEmpty()
        val section = request.section ?: if (request.mediaKind == MediaKind.VIDEO) "videos" else "home"
        val page = pagePath(request.page)
        val root = descriptor.baseUrl
        archives[request.scope]?.let { path ->
            return "$root/$path/${archiveSlug(query) ?: return null}/$page"
        }
        if (request.scope != SearchScope.ALL) return null
        if (query.isNotBlank()) return "$root/$page?s=${HtmlUrlCleaner.encodeQueryParam(query)}"
        return "$root/$section/$page".takeIf { section in sections }
    }

    override fun parse(uri: URI): ResolvedLink? {
        val host = uri.host.lowercase()
        val path = uri.rawPath.trim('/').split('/').filter(String::isNotEmpty)
        if (host == HUB) return feed(uri, path)
        val slug = path.firstOrNull() ?: return null
        if (host !in publishers || slug in excluded || gallerySlug(HtmlUrlCleaner.decodePathSegment(slug)) == null || path.size > 2) return null
        val canonical = "https://$host/$slug/"
        val key = "$host:$slug"
        if (path.size == 2 && path.last() == "videos") return ResolvedLink.Video(descriptor.id, "$key:videos", "${canonical}videos/")
        if (path.size == 2 && (path.last().toIntOrNull() ?: 0) < 2) return null
        return ResolvedLink.Gallery(descriptor.id, key, canonical)
    }

    private fun feed(uri: URI, path: List<String>): ResolvedLink? {
        val paged = path.getOrNull(path.size - 2) == "page"
        val page = if (paged) path.last().toIntOrNull()?.takeIf { it > 0 } ?: return null else 1
        val route = if (paged) path.dropLast(2) else path
        val query = GalleryUrlUtils.queryParameter(uri, "s")
        if (query != null && (query.isBlank() || route.isNotEmpty())) return null
        if (route.singleOrNull() == MODELS) return ResolvedLink.Directory(descriptor.id, MODELS, directoryUrl(page))
        if (route.size == 2) {
            val scope = archives.entries.find { it.value == route.first() }?.key ?: return null
            val slug = HtmlUrlCleaner.decodePathSegment(route.last())
            gallerySlug(slug) ?: return null
            return ResolvedLink.Feed(FeedRequest(descriptor.id, scope = scope, query = slug, page = page))
        }
        val section = if (route.isEmpty()) "home" else route.singleOrNull()?.takeIf { it in sections } ?: return null
        return ResolvedLink.Feed(FeedRequest(descriptor.id, section, query = query, page = page))
    }

    override fun isEmptySearch(doc: Document) =
        doc.selectFirst(".no-results, .wp-block-query-no-results") != null ||
            (
                doc.selectFirst(".featured__post.magezix-main-blog-wrap") != null &&
                    doc.selectFirst(".featured__post-single") == null
                )

    private inline fun <T> cards(doc: Document, build: (ResolvedLink, String, String) -> T?): List<T> =
        doc.select(".featured__post-single, article:has(.post-title)").mapNotNull { card ->
            val link = card.selectFirst(".post-title a[href]") ?: return@mapNotNull null
            val target = resolve(link.absUrl("href")) ?: return@mapNotNull null
            val title = link.text().ifBlank { link.attr("title") }.ifBlank { return@mapNotNull null }
            val cover = image(card.selectFirst(".post-thumb img, img.wp-post-image")).orEmpty()
            build(target, title, cover)
        }

    override fun items(doc: Document): List<MediaItem> = cards(doc) { work, title, cover ->
        when (work) {
            is ResolvedLink.Gallery -> MediaItem(descriptor.id, work.id, work.canonicalUrl, MediaKind.PHOTO, title, cover)
            is ResolvedLink.Video -> MediaItem(descriptor.id, work.id, work.canonicalUrl, MediaKind.VIDEO, title, cover)
            else -> null
        }
    }

    fun models(doc: Document): List<DirectoryEntry> = cards(doc) { work, title, cover ->
        val request = (work as? ResolvedLink.Feed)?.request ?: return@cards null
        val id = request.query?.takeIf { request.scope == SearchScope.AUTHOR } ?: return@cards null
        DirectoryEntry(descriptor.id, id, title, requireFeedUrl(request), request.scope, coverUrl = cover)
    }.distinctBy { it.id }

    override fun metadata(doc: Document): ExtractedGalleryMetadata {
        val links = doc.select(".post-information a[href]").mapNotNull { link ->
            val request = (resolve(link.absUrl("href")) as? ResolvedLink.Feed)?.request ?: return@mapNotNull null
            val slug = request.query ?: return@mapNotNull null
            val name = link.text().takeIf(String::isNotBlank) ?: return@mapNotNull null
            request.scope to TagRef(slug, name, "tag", requireFeedUrl(request))
        }.distinctBy { it.second.url }
        return ExtractedGalleryMetadata(
            authors = links.filter { it.first == SearchScope.AUTHOR }.map { (_, ref) ->
                AuthorRef(ref.slug, ref.label, role = "模特", url = ref.url)
            },
            tags = links.filter { it.first == SearchScope.TAG }.map { it.second },
        )
    }

    override fun pageUrls(doc: Document, canonical: String): List<String> {
        val count = doc.select("a.post-page-numbers, .page-links a").eachAttr("abs:href")
            .filter { album(it)?.canonicalUrl == canonical }
            .mapNotNull { it.substringBefore('?').trimEnd('/').substringAfterLast('/').toIntOrNull() }
            .maxOrNull() ?: 1
        return checkedPages(count) { pageUrl(canonical, it) }
    }

    private fun pageUrl(canonical: String, page: Int) = if (page == 1) canonical else "$canonical$page/"

    override fun isPageUrl(url: String, identity: PhotoPageIdentity) =
        url == pageUrl(identity.canonicalUrl, identity.contentPage)

    fun videoDetail(doc: Document, work: ResolvedLink.Video): VideoDetail {
        val title = doc.selectFirst("h1.pixibb-videos-heading, h1.post-main-title")?.text().orEmpty()
        if (title.isBlank()) throw SiteException.ParseError("未找到 PixiBB 视频标题", descriptor.id)
        val cover = descriptor.publicMediaUrl(doc.location(), doc.selectFirst("meta[property=og:image]")?.attr("content"))
        val info = metadata(doc)
        val item = MediaItem(
            descriptor.id, work.id, work.canonicalUrl, MediaKind.VIDEO, title, cover.orEmpty(),
            author = info.authors.firstOrNull(), tags = info.tags,
        )
        // 第 1..N 集按页面出现位置编号；外站或无关嵌入跳号但不重编，来源与集号始终一致。
        val slots = doc.select(".pixibb-video-card[data-embed]").eachAttr("data-embed") +
            listOfNotNull(doc.selectFirst("iframe#pixibb-player-iframe")?.attr("src"))
        val players = slots.asSequence().distinct().withIndex()
            .filter { (_, url) -> player.matches(url) }
            .map { (position, url) -> ExternalPlayerLink("第 ${position + 1} 集", url, "MyVidPlay") }
            .toList().ifEmpty { listOf(ExternalPlayerLink("打开站点播放器", item.url, descriptor.displayName)) }
        return VideoDetail(
            item, externalPlayers = players, tags = info.tags, authors = info.authors, related = related(doc, item),
        )
    }
}

private const val TAG = "PixiBB"

private class PixiBBArchive(private val client: HttpClientAdapter) :
    PagedAlbumSite(client, PixiBBRoutes), VideoSource, DirectorySource {
    override val directorySource: DirectorySource = this
    override fun directorySections() = descriptor.sections.filter { it.isDirectory }

    override suspend fun loadDirectory(section: String, page: Int, query: String?): List<DirectoryEntry> {
        if (section != MODELS || page < 1) throw SiteException.Unsupported("模特目录地址无效", id)
        if (!query.isNullOrBlank()) return if (page == 1) findModel(query.trim()) else emptyList()
        val url = PixiBBRoutes.directoryUrl(page)
        val (doc, _) = try {
            fetchGalleryDocument(client, descriptor, url)
        } catch (error: SiteException.NotFound) {
            if (page == 1) throw error
            RavenLog.w(TAG, "PixiBB 模特目录第 $page 页不存在，按无更多数据返回 (" + error.javaClass.simpleName + ")")
            return emptyList()
        }
        if (linkResolver.canonicalize(doc.location()) != url) {
            // Requesting past the last page redirects to page 1: that is the end of the directory.
            if (page > 1 && linkResolver.canonicalize(doc.location()) == PixiBBRoutes.directoryUrl(1)) {
                return emptyList()
            }
            throw SiteException.ParseError("模特目录页码不符", id)
        }
        return PixiBBRoutes.models(doc).ifEmpty { throw SiteException.ParseError("未找到模特目录", id) }
    }

    private suspend fun findModel(query: String): List<DirectoryEntry> {
        val request = FeedRequest(id, scope = SearchScope.AUTHOR, query = query)
        val url = linkResolver.requireFeedUrl(request)
        val first = try {
            loadFeed(request).items.firstOrNull()
        } catch (error: SiteException.NotFound) {
            RavenLog.w(TAG, "PixiBB 模特搜索无结果，返回空目录 (" + error.javaClass.simpleName + ")")
            return emptyList()
        } ?: return emptyList()
        return listOf(DirectoryEntry(id, url.trimEnd('/').substringAfterLast('/'), query, url, request.scope, coverUrl = first.coverUrl))
    }

    override val videoSource: VideoSource = this

    override suspend fun loadVideoDetail(url: String): VideoDetail {
        val work = linkResolver.resolve(url) as? ResolvedLink.Video ?: throw SiteException.Unsupported("视频地址无效", id)
        val (doc, _) = fetchGalleryDocument(client, descriptor, work.canonicalUrl, allowCache = false)
        if (linkResolver.resolve(doc.location()) != work) throw SiteException.ParseError("视频页跳转到其他作品", id)
        return PixiBBRoutes.videoDetail(doc, work)
    }
}
