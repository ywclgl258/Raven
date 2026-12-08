package com.raven.app.sites.comic

import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSection
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.HomeFeed
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.GallerySource
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.SeriesSource
import kotlinx.coroutines.CancellationException

internal fun jmcomicSeriesSource(plugin: JmcomicSitePlugin): SeriesSource = object : SeriesSource {
    override suspend fun loadChapters(seriesId: String): List<MediaItem> {
        val cleanId = seriesId.trim()
        if (!plugin.isValidId(cleanId)) {
            throw SiteException.ParseError("无法识别禁漫天堂漫画编号：$seriesId", siteId = SiteId.JMCOMIC)
        }
        return plugin.withMirror { host ->
            val doc = plugin.fetchDocument(
                plugin.canonicalResourceUrl(JmcomicSitePlugin.ResourceIdentity("album", cleanId)),
                host,
            )
            plugin.buildChapterFeed(plugin.parseAlbum(doc, cleanId)).items
        }
    }
}

internal fun jmcomicFeedSource(plugin: JmcomicSitePlugin): FeedSource = object : FeedSource {
    override suspend fun loadHome(language: ComicLanguage): HomeFeed {
        val page = loadFeed(FeedRequest(siteId = SiteId.JMCOMIC, section = "latest", page = 1))
        val popularRequest = FeedRequest(
            siteId = SiteId.JMCOMIC,
            section = JmcomicSitePlugin.POPULAR_SECTION.id,
            sort = JmcomicSitePlugin.POPULAR_SECTION.defaultSort,
        )
        val popular = runCatching { loadFeed(popularRequest) }
            .onFailure { if (it is CancellationException) throw it }.getOrNull()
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
        return HomeFeed(
            siteId = SiteId.JMCOMIC,
            heroItems = popular?.items?.take(6) ?: page.items.take(6),
            sections = sections,
            primaryFeedPage = page,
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
    override suspend fun search(request: FeedRequest): FeedPage = plugin.executeFeed(request)

    override val supportedScopes: Set<SearchScope> = setOf(
        SearchScope.ALL,
        SearchScope.TAG,
        SearchScope.AUTHOR,
    )

    override fun supportedSearchSorts(scope: SearchScope): List<FeedSort> = JmcomicSitePlugin.SEARCH_SORTS
}

internal fun jmcomicGallerySource(plugin: JmcomicSitePlugin): GallerySource = object : GallerySource {
    override suspend fun loadGalleryDetail(url: String): GalleryDetail {
        val identity = plugin.parseIdentity(url)
            ?: throw SiteException.ParseError("无法识别禁漫天堂漫画地址：$url", siteId = SiteId.JMCOMIC)
        val album = if (identity.kind == "album") {
            plugin.withMirror { host ->
                val doc = plugin.fetchDocument(plugin.canonicalResourceUrl(identity), host)
                plugin.parseAlbum(doc, identity.id)
            }
        } else {
            null
        }
        val chapter = plugin.loadChapter(album?.readingId ?: identity.id, forceReload = false)
        return plugin.buildGalleryDetail(album, chapter)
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
                identity.kind == "photo" && plugin.parsePositiveInt(parsed.fragment) != null ->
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
                    canonicalUrl = if (pageIndex != null) "$base#$pageIndex" else base,
                    pageIndex = pageIndex,
                )
            }
            else -> null
        }
    }
}
