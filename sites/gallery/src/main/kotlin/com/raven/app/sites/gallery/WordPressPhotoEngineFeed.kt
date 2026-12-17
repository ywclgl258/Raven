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
import org.jsoup.nodes.Document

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
            request.scope == SearchScope.ALL -> FeedPage(items = emptyList(), title = feedTitle(request))
            // The scoped listing's page numbers say nothing about the keyword results.
            SearchScope.ALL in supportedScopes -> this.searchFeed(request.copy(page = 1, scope = SearchScope.ALL))
            else -> FeedPage(items = emptyList(), title = feedTitle(request))
        }
    }
}

private suspend fun WordPressPhotoEngine.loadFeedDocument(request: FeedRequest): FeedPage {
    val page = request.page.coerceAtLeast(1)
    val url = resolveFeedUrl(request)
    val timeout = if (request.query.isNullOrBlank()) null else 40_000L
    val (doc, fromCache) = this.fetchDocument(url, timeoutMs = timeout)
    if (timeout != null && config.routeScheme !is PhotoRouteScheme.GalleryEpicRoutes &&
        !sameListedFeed(resolve(url), resolve(doc.location()))
    ) {
        throw SiteException.ParseError("${descriptor.displayName} 搜索结果跳转到了其他列表", descriptor.id)
    }
    return parseFeedDocument(doc, request.copy(page = page), fromCache)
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
        val (doc, fromCache) = try {
            this.fetchDocument(url)
        } catch (error: SiteException.NotFound) {
            if (page > 1) return FeedPage(items = emptyList(), title = feedTitle(normalized))
            throw error
        }
        val entries = directoryEntriesFor(activeDirConfig, doc, normalized)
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
        val parsedTotal = activeDirConfig.directoryTotalPages?.invoke(doc) ?: parseTotalPages(doc)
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
private fun WordPressPhotoEngine.directoryEntriesFor(
    dirConfig: DirectoryConfig,
    doc: Document,
    request: FeedRequest,
): List<DirectoryEntry> {
    val entries = dirConfig.parser(doc, descriptor)
    val query = request.query?.trim().orEmpty()
    if (query.isEmpty() || request.scope != SearchScope.CHARACTER) return entries
    return entries.filter { it.title.contains(query, ignoreCase = true) }
}

private val PHOTO_ENGINE_NUMERIC_REGEX = Regex("^[1-9]\\d*$")
