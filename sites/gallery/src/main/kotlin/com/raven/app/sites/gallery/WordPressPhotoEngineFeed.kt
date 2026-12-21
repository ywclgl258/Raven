package com.raven.app.sites.gallery

import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.common.log.LogRedactor
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.DirectoryEntry
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSection
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.HomeFeed
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteException
import com.raven.app.core.sitespi.numberedFeedPage
import com.raven.app.core.sitespi.filterDirectory

/** Home, feed, and search loading for [WordPressPhotoEngine]. */

internal suspend fun WordPressPhotoEngine.loadHomePage(language: ComicLanguage): HomeFeed {
    val primary = loadFeed(
        FeedRequest(
            siteId = descriptor.id,
            section = "latest",
            sort = FeedSort.NEWEST,
            language = language,
            page = 1,
        ),
    )
    return HomeFeed(
        siteId = descriptor.id,
        heroItems = primary.items.take(5),
        sections = listOf(
            FeedSection(
                id = "latest",
                title = "最新写真",
                subtitle = "刚发布的写真",
                items = primary.items,
                seeAllRequest = FeedRequest(siteId = descriptor.id, section = "latest", page = 1),
            ),
        ),
        primaryFeedPage = primary,
        fromCache = primary.fromCache,
    )
}

internal suspend fun WordPressPhotoEngine.loadFeedPage(request: FeedRequest): FeedPage {
    if (!request.query.isNullOrBlank() && request.scope !in supportedScopes) {
        throw SiteException.Unsupported("${descriptor.displayName} 不支持此搜索范围，请浏览分类", descriptor.id)
    }
    val page = request.page.coerceAtLeast(1)
    return try {
        this.loadFeedDocument(request.copy(page = page))
    } catch (error: SiteException.NotFound) {
        if (request.query.isNullOrBlank()) throw error
        when {
            request.scope == SearchScope.ALL || config.routeScheme is PhotoRouteScheme.GalleryEpicRoutes ->
                FeedPage(items = emptyList(), title = feedTitle(request))
            // The scoped listing's page numbers say nothing about the keyword results.
            SearchScope.ALL in supportedScopes -> this.searchFeed(request.copy(page = 1, scope = SearchScope.ALL))
            else -> FeedPage(items = emptyList(), title = feedTitle(request))
        }
    }
}

private suspend fun WordPressPhotoEngine.loadFeedDocument(request: FeedRequest): FeedPage {
    val page = request.page.coerceAtLeast(1)
    val epic = config.routeScheme is PhotoRouteScheme.GalleryEpicRoutes
    val target = if (epic && !request.query.isNullOrBlank()) {
        resolveEpicWorkFeed(request) ?: return FeedPage(emptyList(), title = feedTitle(request))
    } else request
    val url = resolveFeedUrl(target)
    val timeout = if (request.query.isNullOrBlank()) null else 40_000L
    val source = fetchPage(url, timeoutMs = timeout)
    if (timeout != null) {
        val valid = if (epic) sameEpicPath(url, source.location) else sameListedFeed(resolve(url), resolve(source.location))
        if (!valid) throw SiteException.ParseError("${descriptor.displayName} 搜索结果跳转到了其他列表", descriptor.id)
    }
    val normalized = request.copy(page = page)
    return cardParser.rustFeed(source, normalized)
        ?: parseFeedDocument(source.document(), normalized, source.fromCache)
}

// FeedSource callers need works, while SearchSource intentionally returns a directory.
// Name lookup always starts at directory page one. Only the exact match is followed,
// and the requested page belongs to that author's works, never to the directory.
private suspend fun WordPressPhotoEngine.resolveEpicWorkFeed(request: FeedRequest): FeedRequest? {
    val query = request.query.orEmpty().trim()
    val lookup = resolveFeedUrl(request.copy(page = 1))
    val scope = when (GalleryUrlUtils.parseUri(lookup)?.rawPath) {
        "/en/cosers/1" -> SearchScope.AUTHOR
        "/en/characters/1" -> SearchScope.CHARACTER
        else -> return request
    }
    if (scope == SearchScope.CHARACTER && request.page > 1) return null
    val source = fetchPage(lookup, timeoutMs = 40_000L)
    if (!sameEpicPath(lookup, source.location)) {
        throw SiteException.ParseError("GalleryEpic 目录跳转到了其他列表", descriptor.id)
    }
    val directory = source.rustDirectory(descriptor) ?: source.document().let { doc ->
        EpicDirectory(parseDirectoryDocument(doc, descriptor), null, looksEmpty(doc))
    }
    if (directory.entries.isEmpty() && !directory.explicitlyEmpty) {
        throw SiteException.ParseError("GalleryEpic 未返回可识别的目录", descriptor.id)
    }
    val entry = directory.entries.firstOrNull {
        it.kind == scope && it.title.trim().equals(query, ignoreCase = true) && PHOTO_ENGINE_NUMERIC_REGEX.matches(it.id)
    } ?: return null
    return request.copy(query = entry.id, scope = scope, section = null, category = null)
}

private fun sameEpicPath(expected: String, actual: String): Boolean {
    val requested = GalleryUrlUtils.parseUri(expected) ?: return false
    val returned = GalleryUrlUtils.parseUri(actual) ?: return false
    return requested.scheme.equals(returned.scheme, ignoreCase = true) &&
        requested.host.equals(returned.host, ignoreCase = true) &&
        requested.rawPath.trimEnd('/') == returned.rawPath.trimEnd('/') &&
        GalleryUrlUtils.queryParameter(requested, "coserName") == GalleryUrlUtils.queryParameter(returned, "coserName")
}

/**
 * Accepts WordPress normalisation of a search URL (`/tag/Cosplay/` -> `/tag/cosplay/`, trailing
 * slashes, `?paged=N` vs `/page/N/`, `/search/<q>/` vs `/?s=<q>`) while still rejecting redirects
 * to an unrelated listing, category, or page (the pagination anti-loop check).
 */
private fun sameListedFeed(expected: ResolvedLink?, actual: ResolvedLink?): Boolean {
    if (expected !is ResolvedLink.Feed || actual !is ResolvedLink.Feed) return false
    val a = expected.request
    val b = actual.request
    return a.page == b.page &&
        a.scope == b.scope &&
        a.query.orEmpty().trim().equals(b.query.orEmpty().trim(), ignoreCase = true) &&
        a.category.orEmpty().trim().equals(b.category.orEmpty().trim(), ignoreCase = true)
}

internal suspend fun WordPressPhotoEngine.searchFeed(request: FeedRequest): FeedPage {
    val page = request.page.coerceAtLeast(1)
    val siteId = descriptor.id
    val normalized = request.copy(
        siteId = siteId,
        page = page,
        query = request.query?.trim(),
    )
    val trimmedQuery = normalized.query.orEmpty()
    if (trimmedQuery.isBlank() && normalized.category.isNullOrBlank() && normalized.section.isNullOrBlank()) {
        return FeedPage(items = emptyList(), title = feedTitle(normalized))
    }
    val dirConfig = config.directoryConfig
    val useDirectorySearch = dirConfig != null && dirConfig.isDirectorySearch && (
        normalized.scope == SearchScope.ALL ||
            (
                config.routeScheme is PhotoRouteScheme.GalleryEpicRoutes &&
                    trimmedQuery.isNotBlank() &&
                    !PHOTO_ENGINE_NUMERIC_REGEX.matches(trimmedQuery) &&
                    (normalized.scope == SearchScope.AUTHOR || normalized.scope == SearchScope.CHARACTER)
                )
        )
    if (useDirectorySearch) {
        val activeDirConfig = requireNotNull(dirConfig)
        val url = resolveFeedUrl(normalized)
        val source = try {
            fetchPage(url)
        } catch (error: SiteException.NotFound) {
            if (page > 1) return FeedPage(items = emptyList(), title = feedTitle(normalized))
            throw error
        }
        val fromCache = source.fromCache
        val doc by lazy(LazyThreadSafetyMode.NONE) { source.document() }
        val directory = source.rustDirectory(descriptor)
        val entries = directoryEntriesFor(directory?.entries ?: activeDirConfig.parser(doc, descriptor), normalized)
        if (entries.isEmpty()) {
            if (trimmedQuery.isNotEmpty() || looksEmpty(doc)) {
                return FeedPage(items = emptyList(), title = feedTitle(normalized), fromCache = fromCache)
            }
            RavenLog.w(PHOTO_ENGINE_LOG_TAG, "${descriptor.id.value} directory search returned no entries url=${LogRedactor.redactUrl(url)}")
            throw SiteException.ParseError(
                message = "${descriptor.displayName} 目录搜索未返回可识别结果，请稍后重试",
                siteId = siteId,
            )
        }
        val parsedTotal = directory?.totalPages ?: activeDirConfig.directoryTotalPages?.invoke(doc) ?: parseTotalPages(doc)
        return numberedFeedPage(
            items = entries.map { entry ->
                MediaItem(
                    siteId = siteId,
                    id = entry.id,
                    url = entry.url,
                    kind = descriptor.primaryKind,
                    title = entry.title,
                    coverUrl = entry.coverUrl,
                    pageCount = entry.itemCount,
                    extra = mapOf(
                        "isDirectoryEntry" to "true",
                        "directoryKind" to entry.kind.name,
                    ),
                )
            },
            page = page,
            lastPage = parsedTotal,
            title = feedTitle(normalized),
            fromCache = fromCache,
        )
    }
    return loadFeed(normalized)
}

/** GalleryEpic character names are matched client-side on the shared characters directory page. */
private fun directoryEntriesFor(entries: List<DirectoryEntry>, request: FeedRequest): List<DirectoryEntry> {
    if (request.scope != SearchScope.CHARACTER) return entries
    return entries.filterDirectory(request.query, includeId = false)
}

private val PHOTO_ENGINE_NUMERIC_REGEX = Regex("^[1-9]\\d*$")
