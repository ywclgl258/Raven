package com.raven.app.sites.gallery

import com.raven.app.core.common.RustParsers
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
import com.raven.app.core.sitespi.SitePageParser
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
        request.rustGalleryUrl(204, root, section)?.let { return it }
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

    override fun items(doc: Document): List<MediaItem> = cards(doc, ::media)

    private fun media(work: ResolvedLink, title: String, cover: String): MediaItem? = when (work) {
        is ResolvedLink.Gallery -> MediaItem(descriptor.id, work.id, work.canonicalUrl, MediaKind.PHOTO, title, cover)
        is ResolvedLink.Video -> MediaItem(descriptor.id, work.id, work.canonicalUrl, MediaKind.VIDEO, title, cover)
        else -> null
    }

    private fun model(work: ResolvedLink, title: String, cover: String): DirectoryEntry? {
        val request = (work as? ResolvedLink.Feed)?.request ?: return null
        val id = request.query?.takeIf { request.scope == SearchScope.AUTHOR } ?: return null
        return DirectoryEntry(descriptor.id, id, title, requireFeedUrl(request), request.scope, coverUrl = cover)
    }

    fun models(doc: Document): List<DirectoryEntry> = cards(doc, ::model).distinctBy { it.id }

    private fun <T : Any> RustParsers.Frame.rows(base: String, build: (ResolvedLink, String, String) -> T?): List<T> =
        buildList {
            while (hasRemaining()) {
                val href = GalleryUrlUtils.resolveAbsoluteUrl(text(), base)
                val name = text()
                val raw = imageSources(base).firstOrNull { !GalleryUrlUtils.isLikelyAdOrIconUrl(it) }
                val cover = descriptor.publicMediaUrl(base, raw)?.takeUnless(GalleryUrlUtils::isLikelyAdOrIconUrl)
                // The shared album card frame also carries BuonDua's background, page count and tags.
                require(text().isEmpty() && int() == -1 && int() == 0)
                val work = href?.let(::resolve) ?: continue
                if (name.isNotBlank()) build(work, name, cover.orEmpty())?.let { add(it) }
            }
        }

    fun nativeModels(page: GalleryHttpPage): List<DirectoryEntry>? =
        SitePageParser(234).decode(page.html, page.parsedFrame) { rows(page.location, ::model).distinctBy { it.id } }

    fun nativeVideo(page: GalleryHttpPage, work: ResolvedLink.Video): VideoDetail? = SitePageParser(235).decode(page.html, page.parsedFrame) {
        val title = text()
        if (title.isBlank()) throw SiteException.ParseError("未找到 PixiBB 视频标题", descriptor.id)
        val cover = descriptor.publicMediaUrl(page.location, text())
        val info = metadata(List(count(8)) { GalleryUrlUtils.resolveAbsoluteUrl(text(), page.location).orEmpty() to text() })
        val slots = List(count(4)) { text() }
        val cards = rows(page.location, ::media)
        videoDetail(work, title, cover, info, slots, cards)
    }

    override fun metadata(doc: Document): ExtractedGalleryMetadata =
        metadata(doc.select(".post-information a[href]").map { it.absUrl("href") to it.text() })

    override fun metadata(refs: List<Pair<String, String>>): ExtractedGalleryMetadata {
        val links = refs.mapNotNull { (href, label) ->
            val request = (resolve(href) as? ResolvedLink.Feed)?.request ?: return@mapNotNull null
            val slug = request.query ?: return@mapNotNull null
            val name = label.takeIf(String::isNotBlank) ?: return@mapNotNull null
            request.scope to TagRef(slug, name, "tag", requireFeedUrl(request))
        }.distinctBy { it.second.url }
        return ExtractedGalleryMetadata(
            authors = links.filter { it.first == SearchScope.AUTHOR }.map { (_, ref) ->
                AuthorRef(ref.slug, ref.label, role = "模特", url = ref.url)
            },
            tags = links.filter { it.first == SearchScope.TAG }.map { it.second },
        )
    }

    override fun pageUrls(doc: AlbumDocument, canonical: String): List<String> {
        val count = doc.links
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
        val slots = doc.select(".pixibb-video-card[data-embed]").eachAttr("data-embed") +
            listOfNotNull(doc.selectFirst("iframe#pixibb-player-iframe")?.attr("src"))
        return videoDetail(work, title, cover, metadata(doc), slots, items(doc))
    }

    private fun videoDetail(
        work: ResolvedLink.Video, title: String, cover: String?, info: ExtractedGalleryMetadata,
        slots: List<String>, cards: List<MediaItem>,
    ): VideoDetail {
        val item = MediaItem(
            descriptor.id, work.id, work.canonicalUrl, MediaKind.VIDEO, title, cover.orEmpty(),
            author = info.authors.firstOrNull(), tags = info.tags,
        )
        // 第 1..N 集按页面出现位置编号；外站或无关嵌入跳号但不重编，来源与集号始终一致。
        val episodes = RustParsers.request(217, { strings(slots) }) {
            buildList<ExternalPlayerLink> {
                while (hasRemaining()) {
                    val index = int()
                    val number = int()
                    require(index in slots.indices && number in 1..slots.size && player.matches(slots[index]))
                    add(ExternalPlayerLink("第 $number 集", slots[index], "MyVidPlay"))
                }
            }
        }
        if (episodes == null) throw SiteException.ParseError("无法解析 PixiBB 播放器", descriptor.id)
        val players = episodes.ifEmpty { listOf(ExternalPlayerLink("打开站点播放器", item.url, descriptor.displayName)) }
        return VideoDetail(
            item, externalPlayers = players, tags = info.tags, authors = info.authors,
            related = cards.distinctBy { it.browseKey }.filterNot { it.browseKey == item.browseKey }.take(24),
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
        val source = try {
            fetchGalleryPage(client, descriptor, url, parser = SitePageParser(234))
        } catch (error: SiteException.NotFound) {
            if (page == 1) throw error
            RavenLog.w(TAG, "PixiBB 模特目录第 $page 页不存在，按无更多数据返回 (" + error.javaClass.simpleName + ")")
            return emptyList()
        }
        if (linkResolver.canonicalize(source.location) != url) {
            // Requesting past the last page redirects to page 1: that is the end of the directory.
            if (page > 1 && linkResolver.canonicalize(source.location) == PixiBBRoutes.directoryUrl(1)) {
                return emptyList()
            }
            throw SiteException.ParseError("模特目录页码不符", id)
        }
        return PixiBBRoutes.nativeModels(source) ?: throw SiteException.ParseError("未找到模特目录", id)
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
        val source = fetchGalleryPage(client, descriptor, work.canonicalUrl, allowCache = false, parser = SitePageParser(235))
        if (linkResolver.resolve(source.location) != work) throw SiteException.ParseError("视频页跳转到其他作品", id)
        return PixiBBRoutes.nativeVideo(source, work) ?: throw SiteException.ParseError("无法解析 PixiBB 视频页", id)
    }
}
