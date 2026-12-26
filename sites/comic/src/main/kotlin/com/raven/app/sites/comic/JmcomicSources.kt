package com.raven.app.sites.comic

import com.raven.app.core.common.SearchQueryProfile
import com.raven.app.core.common.SearchScriptHint
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSection
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.HomeFeed
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.GallerySource
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.SeriesSource
import com.raven.app.core.sitespi.WorkCommentSource
import com.raven.app.core.sitespi.discussionPage
import com.raven.app.core.sitespi.progressiveHomeFeed
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.last

private suspend fun JmcomicSitePlugin.loadAlbum(albumId: String, preferredHost: String? = null) =
    withMirror(preferredHost) { host ->
        val url = canonicalResourceUrl(JmcomicSitePlugin.ResourceIdentity("album", albumId))
        parseAlbum(fetchPublicPage(url, host, parser = htmlParser.albumParser(albumId)), albumId)
    }

private fun JmcomicSitePlugin.ParsedAlbum.missingChapter(id: String) = GalleryDetail(
    item = item.copy(
        kind = MediaKind.SERIAL_COMIC,
        extra = item.extra + mapOf("comicId" to item.id, "missingChapterId" to "chapter-$id", "requireChapterMatch" to "true"),
    ),
    description = description,
    pageCount = 0,
    chaptersUrl = "${item.url}#${JmcomicSitePlugin.CHAPTERS_FRAGMENT}",
)

private fun JmcomicSitePlugin.albumContext(url: ComicUrl): String? =
    url.fragment?.takeIf { it.startsWith("album=") }?.substringAfter('=')?.takeIf(::isValidId)

internal fun jmcomicSeriesSource(plugin: JmcomicSitePlugin): SeriesSource = object : SeriesSource {
    override suspend fun loadChapters(seriesId: String): List<MediaItem> {
        val cleanId = seriesId.trim()
        if (!plugin.isValidId(cleanId)) {
            throw SiteException.ParseError("无法识别禁漫天堂漫画编号：$seriesId", siteId = SiteId.JMCOMIC)
        }
        return plugin.buildChapterFeed(plugin.loadAlbum(cleanId)).items
    }
}

internal fun jmcomicFeedSource(plugin: JmcomicSitePlugin): FeedSource = object : FeedSource {
    override suspend fun loadHome(language: ComicLanguage): HomeFeed = homeUpdates(language).last()

    override fun homeUpdates(
        language: ComicLanguage,
        mediaKind: MediaKind?,
    ): Flow<HomeFeed> {
        val popularRequest = FeedRequest(
            siteId = SiteId.JMCOMIC,
            section = JmcomicSitePlugin.POPULAR_SECTION.id,
            sort = JmcomicSitePlugin.POPULAR_SECTION.defaultSort,
        )
        return progressiveHomeFeed(
            concurrent = false,
            loadPrimary = { loadFeed(FeedRequest(siteId = SiteId.JMCOMIC, section = "latest", page = 1)) },
            loadSecondary = {
                runCatching { loadFeed(popularRequest) }
                    .onFailure { if (it is CancellationException) throw it }
                    .getOrNull()
            },
            assemble = { page, popular ->
                val sections = buildList {
                    if (popular != null && popular.items.isNotEmpty()) {
                        add(
                            FeedSection(
                                id = JmcomicSitePlugin.POPULAR_SECTION.id,
                                title = JmcomicSitePlugin.POPULAR_SECTION.title,
                                items = popular.items,
                                seeAllRequest = popularRequest,
                                isRanked = true,
                            ),
                        )
                    }
                }
                HomeFeed(
                    siteId = SiteId.JMCOMIC,
                    heroItems = popular?.items?.take(6) ?: page.items.take(6),
                    sections = sections,
                    primaryFeedPage = page,
                )
            },
        )
    }

    override suspend fun loadFeed(request: FeedRequest): FeedPage = plugin.executeFeed(request)

    override fun supportedSorts(request: FeedRequest): List<FeedSort> = when {
        plugin.isChaptersRequest(request) -> emptyList()
        !request.query.isNullOrBlank() -> JmcomicSitePlugin.SEARCH_SORTS
        else -> listOf(FeedSort.NEWEST, FeedSort.VIEWS, FeedSort.LIKES, FeedSort.POPULAR)
    }
}

internal fun jmcomicSearchSource(plugin: JmcomicSitePlugin): SearchSource = object : SearchSource {
    override val searchQueryProfile = SearchQueryProfile(enabled = true, scriptHint = SearchScriptHint.ZH_HANS)
    override suspend fun search(request: FeedRequest): FeedPage = plugin.executeFeed(request)

    override val supportedScopes: Set<SearchScope> = setOf(
        SearchScope.ALL,
        SearchScope.TAG,
        SearchScope.AUTHOR,
        SearchScope.CHARACTER,
    )

    override fun supportedSearchSorts(scope: SearchScope): List<FeedSort> = JmcomicSitePlugin.SEARCH_SORTS
}

private fun JmcomicSitePlugin.albumTarget(url: String): Pair<JmcomicSitePlugin.ResourceIdentity, String?> {
    val parsed = parseSiteUrl(url)
    val identity = parsed?.let { parseIdentity(it) }
        ?: throw SiteException.ParseError("无法识别禁漫天堂漫画地址", siteId = id)
    return identity to if (identity.kind == "album") identity.id else albumContext(parsed)
}

internal fun JmcomicSitePlugin.albumComments() = WorkCommentSource { url, offset ->
    val albumId = albumTarget(url).second
        ?: throw SiteException.Unsupported("请从作品页打开评论", siteId = id)
    // The isolated reader accepts album GETs but cannot run the mirror discovery probe.
    val album = loadAlbum(albumId, parseSiteUrl(url)?.host ?: descriptor.defaultHost)
    album.comments.discussionPage(albumId, offset) { !it.startsWith("jm-c-") }
}

internal fun jmcomicGallerySource(plugin: JmcomicSitePlugin): GallerySource = object : GallerySource {
    override suspend fun loadGalleryDetail(url: String): GalleryDetail {
        val (identity, albumId) = plugin.albumTarget(url)
        val album = albumId?.let { plugin.loadAlbum(it) }
        if (album == null) return plugin.buildGalleryDetail(null, plugin.loadChapter(identity.id, false))
        val episode = if (identity.kind == "photo") {
            album.episodes.firstOrNull { it.id == identity.id } ?: return album.missingChapter(identity.id)
        } else null
        val chapterId = episode?.id ?: album.readingId
        val detail = plugin.buildGalleryDetail(album, plugin.loadChapter(chapterId, false))
        if (episode == null && album.episodes.size < 2) return detail
        val item = if (episode == null) detail.item else detail.item.copy(
            id = "chapter-$chapterId",
            title = "${album.item.title} · ${episode.title}",
        )
        val chapterUrl = plugin.canonicalResourceUrl(JmcomicSitePlugin.ResourceIdentity("photo", chapterId))
        return detail.copy(
            item = item.inJmAlbum(album.item.id, chapterId, chapterUrl),
            chaptersUrl = "${album.item.url}#${JmcomicSitePlugin.CHAPTERS_FRAGMENT}",
        )
    }

    override suspend fun loadGalleryPage(
        detail: GalleryDetail,
        pageIndex: Int,
        forceReload: Boolean,
    ): GalleryPage {
        if (pageIndex !in 1..detail.pageCount) {
            throw SiteException.NotFound("页码超出范围：$pageIndex / ${detail.pageCount}", siteId = SiteId.JMCOMIC)
        }
        if (!forceReload) {
            detail.pages.firstOrNull { it.index == pageIndex && it.imageUrl.isNotBlank() }?.let { return it }
        }
        val pageUrl = detail.pages.firstOrNull { it.index == pageIndex }?.pageUrl
            ?: detail.pages.firstOrNull()?.pageUrl?.substringBefore('#')?.let { "$it#$pageIndex" }
            ?: detail.item.extra["chapterId"]?.takeIf { it.isNotBlank() }?.let { cid ->
                val host = plugin.mirrorRouter.activeHost(
                    plugin.httpClient.currentRouteKey(plugin.mirrorProbeUrls),
                    plugin::probeMirrors,
                )
                "https://$host/photo/$cid#$pageIndex"
            }
            ?: throw SiteException.ParseError("无法定位禁漫天堂章节页地址", siteId = SiteId.JMCOMIC)
        return resolvePageImage(pageUrl = pageUrl, preferOriginal = false, forceReload = forceReload)
    }

    override suspend fun resolvePageImage(
        pageUrl: String,
        preferOriginal: Boolean,
        forceReload: Boolean,
    ): GalleryPage {
        val parsed = plugin.parseSiteUrl(pageUrl)
            ?: throw SiteException.ParseError("无法识别禁漫天堂图页地址：$pageUrl", siteId = SiteId.JMCOMIC)
        val identity = plugin.parseIdentity(parsed)
            ?.takeIf { it.kind == "photo" }
            ?: throw SiteException.ParseError("无法识别禁漫天堂图页地址：$pageUrl", siteId = SiteId.JMCOMIC)
        val pageIndex = plugin.parsePositiveInt(parsed.fragment)
            ?: throw SiteException.ParseError("无法识别禁漫天堂图页编号：$pageUrl", siteId = SiteId.JMCOMIC)
        val reloadFlag = forceReload || parsed.queryParameter("reload") == "1"
        val cdnOffset = parsed.queryParameter("cdn")?.toIntOrNull()?.coerceAtLeast(0) ?: 0
        val chapter = plugin.loadChapter(identity.id, forceReload = reloadFlag)
        return plugin.buildGalleryPage(chapter, pageIndex, cdnOffset)
    }

    override fun reloadUrlOnError(cause: SiteException, page: GalleryPage): String? {
        if (cause is SiteException.NotFound || cause is SiteException.AuthRequired) return null
        if (cause is SiteException.Forbidden && cause.isChallenge) return null
        val parsed = plugin.parseSiteUrl(page.pageUrl) ?: return null
        val currentCdn = parsed.queryParameter("cdn")?.toIntOrNull() ?: 0
        val nextCdn = currentCdn + 1
        if (nextCdn >= JmcomicSitePlugin.CDN_HOST_LIST.size) return null
        return parsed.setQueryParameter("cdn", nextCdn.toString()).toString()
    }
}

internal fun jmcomicLinkResolver(plugin: JmcomicSitePlugin): LinkResolver = object : LinkResolver {
    override fun canHandle(url: String): Boolean = plugin.parseSiteUrl(url) != null

    override fun canonicalize(url: String): String? {
        val parsed = plugin.parseSiteUrl(url) ?: return null
        plugin.parseIdentity(parsed)?.let { identity ->
            val base = plugin.canonicalResourceUrl(identity)
            return when {
                identity.kind == "album" && parsed.fragment == JmcomicSitePlugin.CHAPTERS_FRAGMENT ->
                    "$base#${JmcomicSitePlugin.CHAPTERS_FRAGMENT}"
                identity.kind == "photo" && (plugin.parsePositiveInt(parsed.fragment) != null || plugin.albumContext(parsed) != null) ->
                    "$base#${parsed.fragment}"
                else -> base
            }
        }
        return ComicUrl.parseStrictHttps("${plugin.descriptor.baseUrl}${parsed.encodedPath}")
            ?.withQuery(parsed.queryParams)
            ?.withFragment(null)
            ?.toString()
    }

    override fun resolve(url: String): ResolvedLink? {
        val parsed = plugin.parseSiteUrl(url) ?: return null
        plugin.parseFeedLink(parsed)?.let { return ResolvedLink.Feed(it) }
        val identity = plugin.parseIdentity(parsed) ?: return null
        return when (identity.kind) {
            "album" -> ResolvedLink.Gallery(
                siteId = SiteId.JMCOMIC,
                id = identity.id,
                canonicalUrl = plugin.canonicalResourceUrl(identity),
            )
            "photo" -> {
                val pageIndex = plugin.parsePositiveInt(parsed.fragment)
                val base = plugin.canonicalResourceUrl(identity)
                ResolvedLink.Gallery(
                    siteId = SiteId.JMCOMIC,
                    id = "chapter-${identity.id}",
                    canonicalUrl = if (pageIndex != null || plugin.albumContext(parsed) != null) "$base#${parsed.fragment}" else base,
                    pageIndex = pageIndex,
                )
            }
            else -> null
        }
    }
}
