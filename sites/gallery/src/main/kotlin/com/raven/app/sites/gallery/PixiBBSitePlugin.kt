package com.raven.app.sites.gallery

import com.raven.app.core.model.ExternalPlayerLink
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.VideoSource
import com.raven.app.core.sitespi.publicMediaUrl
import java.net.URI
import org.jsoup.nodes.Document

class PixiBBSitePlugin(http: HttpClientAdapter) : SitePlugin by PixiBBArchive(http)

private const val HUB = "hub.pixibb.com"
private val publishers = listOf("cosplay.pixibb.com", "sexy.pixibb.com", "www.pixieugirls.com")

internal object PixiBBRoutes : AlbumRoutes(
    SiteDescriptor(
        id = SiteId.PIXIBB, displayName = "PixiBB", primaryKind = MediaKind.PHOTO,
        supportedKinds = setOf(MediaKind.PHOTO, MediaKind.VIDEO),
        defaultHost = HUB, mirrorHosts = publishers,
        capabilities = setOf(SiteCapability.FEED, SiteCapability.EXPLORE, SiteCapability.SEARCH, SiteCapability.DUAL_MEDIA),
        sections = listOf(
            SiteSectionSpec("home", "首页"),
            SiteSectionSpec("albums", "写真", mediaKind = MediaKind.PHOTO),
            SiteSectionSpec("videos", "视频", mediaKind = MediaKind.VIDEO),
        ),
        networkProfile = SiteNetworkProfile(
            referer = "https://$HUB/", mediaReferer = "https://$HUB/", mediaDomains = setOf("pixibb.com", "pixieugirls.com"),
        ),
    ),
    ".entry-content .wp-block-image img, .entry-content figure img, .entry-content p > img",
) {
    private val sections = descriptor.sections.map { it.id }
    private val excluded = sections + listOf("page", "login", "register", "about", "contact", "feed", "wp-admin")
    private val player = Regex("""https://myvidplay\.com/e/[a-zA-Z0-9_-]+/?""")

    override fun feedUrl(request: FeedRequest): String? {
        val query = request.query?.trim().orEmpty()
        val section = request.section ?: if (request.mediaKind == MediaKind.VIDEO) "videos" else "home"
        val page = if (request.page > 1) "page/${request.page}/" else ""
        val root = descriptor.baseUrl
        if (query.isNotBlank()) return "$root/$page?s=${HtmlUrlCleaner.encodeQueryParam(query)}"
        return "$root/$section/$page".takeIf { section in sections }
    }

    override fun parse(uri: URI): ResolvedLink? {
        val host = uri.host.lowercase()
        val path = uri.rawPath.trim('/').split('/').filter(String::isNotEmpty)
        if (host == HUB) return feed(uri, path)
        val slug = path.firstOrNull() ?: return null
        if (host !in publishers || slug in excluded || '.' in slug || path.size > 2) return null
        val canonical = "https://$host/$slug/"
        val key = "$host:$slug"
        if (path.last() == "videos") return ResolvedLink.Video(descriptor.id, "$key:videos", "${canonical}videos/")
        if (path.size == 2 && (path.last().toIntOrNull() ?: 0) < 2) return null
        return ResolvedLink.Gallery(descriptor.id, key, canonical)
    }

    private fun feed(uri: URI, path: List<String>): ResolvedLink.Feed? {
        val query = GalleryUrlUtils.queryParameter(uri, "s")
        val section = path.firstOrNull()?.takeIf { it in sections }
        val paging = if (section == null) path else path.drop(1)
        val page = when {
            paging.isEmpty() -> 1
            paging.size == 2 && paging.first() == "page" -> paging.last().toIntOrNull()?.takeIf { it > 0 } ?: return null
            else -> return null
        }
        return ResolvedLink.Feed(FeedRequest(descriptor.id, section ?: "home", query = query, page = page))
    }

    override fun items(doc: Document): List<MediaItem> =
        doc.select(".featured__post-single, article:has(.post-title)").mapNotNull { card ->
            val link = card.selectFirst(".post-title a[href]") ?: return@mapNotNull null
            val title = link.text().ifBlank { link.attr("title") }.ifBlank { return@mapNotNull null }
            val cover = image(card.selectFirst(".post-thumb img, img.wp-post-image")).orEmpty()
            when (val work = resolve(link.absUrl("href"))) {
                is ResolvedLink.Gallery -> MediaItem(descriptor.id, work.id, work.canonicalUrl, MediaKind.PHOTO, title, cover)
                is ResolvedLink.Video -> MediaItem(descriptor.id, work.id, work.canonicalUrl, MediaKind.VIDEO, title, cover)
                else -> null
            }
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
        val item = MediaItem(descriptor.id, work.id, work.canonicalUrl, MediaKind.VIDEO, title, cover.orEmpty())
        // 第 1..N 集按页面出现位置编号；外站或无关嵌入跳号但不重编，来源与集号始终一致。
        val slots = doc.select(".pixibb-video-card[data-embed]").eachAttr("data-embed") +
            listOfNotNull(doc.selectFirst("iframe#pixibb-player-iframe")?.attr("src"))
        val players = slots.asSequence().distinct().withIndex()
            .filter { (_, url) -> player.matches(url) }
            .map { (position, url) -> ExternalPlayerLink("第 ${position + 1} 集", url, "MyVidPlay") }
            .toList().ifEmpty { listOf(ExternalPlayerLink("打开站点播放器", item.url, descriptor.displayName)) }
        return VideoDetail(item, externalPlayers = players)
    }
}

private class PixiBBArchive(private val client: HttpClientAdapter) :
    PagedAlbumSite(client, PixiBBRoutes), SearchSource, VideoSource {
    override val searchSource: SearchSource = this
    override val videoSource: VideoSource = this

    override suspend fun search(request: FeedRequest): FeedPage =
        if (request.query.isNullOrBlank()) FeedPage(items = emptyList()) else loadFeed(request)

    override suspend fun loadVideoDetail(url: String): VideoDetail {
        val work = linkResolver.resolve(url) as? ResolvedLink.Video ?: throw SiteException.Unsupported("视频地址无效", id)
        val (doc, _) = fetchGalleryDocument(client, descriptor, work.canonicalUrl, allowCache = false)
        if (linkResolver.resolve(doc.location()) != work) throw SiteException.ParseError("视频页跳转到其他作品", id)
        return PixiBBRoutes.videoDetail(doc, work)
    }
}
