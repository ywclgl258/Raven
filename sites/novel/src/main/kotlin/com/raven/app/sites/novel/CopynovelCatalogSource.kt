package com.raven.app.sites.novel

import com.raven.app.core.model.AdvancedFilterField
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.DirectoryEntry
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSection
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.HomeFeed
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.sitespi.DirectorySource
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.LruCache
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.offsetFeedPage
import com.raven.app.core.sitespi.pageOffset
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonObject
import com.raven.app.core.sitespi.safeString
import com.raven.app.core.sitespi.safeArray

/** CopyManga light novel feed, search, and theme directory source. */
internal class CopynovelCatalogSource(
    private val api: CopynovelApiClient,
    clockMs: () -> Long,
) : FeedSource, SearchSource, DirectorySource {

    private val themesCache = LruCache<String, List<DirectoryEntry>>(
        maxEntries = 4,
        ttlMs = THEMES_CACHE_TTL_MS,
        clockMs = clockMs,
    )

    override suspend fun loadHome(language: ComicLanguage): HomeFeed = coroutineScope {
        val latestRequest = FeedRequest(SiteId.COPYNOVEL, section = "latest", sort = FeedSort.NEWEST)
        val popularRequest = FeedRequest(SiteId.COPYNOVEL, section = "popular", sort = FeedSort.POPULAR)
        val popularDeferred = async { fetchBooksPage(1, "-popular", null, null, "人气热门") }
        val latestDeferred = async { fetchBooksPage(1, "-datetime_updated", null, null, "最近更新") }
        val popular = popularDeferred.await()
        val latest = latestDeferred.await()
        val sections = buildList {
            if (popular.items.isNotEmpty()) {
                add(FeedSection(id = "popular", title = "人气热门", items = popular.items, seeAllRequest = popularRequest))
            }
            if (latest.items.isNotEmpty()) {
                add(FeedSection(id = "latest", title = "最近更新", items = latest.items, seeAllRequest = latestRequest))
            }
        }
        HomeFeed(
            siteId = SiteId.COPYNOVEL,
            heroItems = popular.items.take(5).ifEmpty { latest.items.take(5) },
            sections = sections,
            primaryFeedPage = latest,
            primaryFeedRequest = latestRequest,
        )
    }

    override suspend fun loadFeed(request: FeedRequest): FeedPage {
        val page = request.page.coerceAtLeast(1)
        val query = request.query?.trim().orEmpty()
        if (query.isNotEmpty()) return searchBooks(query, page, request.scope, request.sort)

        val section = request.section?.trim()?.lowercase().orEmpty()
        val theme = section.removePrefix("theme_").takeIf { section.startsWith("theme_") }
            ?: CopynovelDescriptor.resolveThemeSlug(request.category ?: request.advancedFilters.category)
        val ordering = if (section == "popular" || request.sort == FeedSort.POPULAR) {
            "-popular"
        } else {
            "-datetime_updated"
        }
        val title = when {
            theme != null -> CopynovelDescriptor.THEMES.firstOrNull { it.first == theme }?.second ?: theme
            ordering == "-popular" -> "人气热门"
            else -> "最近更新"
        }
        return fetchBooksPage(page, ordering, theme = theme, author = null, title = title)
    }

    override fun supportedSorts(request: FeedRequest): List<FeedSort> =
        if (!request.query.isNullOrBlank()) supportedSearchSorts(request.scope)
        else listOf(FeedSort.POPULAR, FeedSort.NEWEST)

    override val supportedScopes: Set<SearchScope> = setOf(SearchScope.ALL, SearchScope.TAG, SearchScope.AUTHOR)
    override val supportedFilters: Set<AdvancedFilterField> = setOf(AdvancedFilterField.CATEGORY)

    override fun supportedSearchSorts(scope: SearchScope): List<FeedSort> = when (scope) {
        SearchScope.AUTHOR, SearchScope.TAG -> listOf(FeedSort.POPULAR, FeedSort.NEWEST)
        else -> listOf(FeedSort.RELEVANCE)
    }

    override suspend fun search(request: FeedRequest): FeedPage {
        val query = request.query?.trim().orEmpty()
        if (query.isEmpty()) throw SiteException.ParseError("拷贝轻小说搜索关键词不能为空", siteId = SiteId.COPYNOVEL)
        return searchBooks(query, request.page.coerceAtLeast(1), request.scope, request.sort)
    }

    override fun directorySections(): List<SiteSectionSpec> = listOf(CopynovelDescriptor.THEMES_SECTION)

    override suspend fun loadDirectory(section: String, page: Int, query: String?): List<DirectoryEntry> {
        if (page > 1) return emptyList()
        val all = themesCache.getOrPutSuspend("themes") { fetchAllThemes() }
        val filter = query?.trim()?.takeIf { it.isNotEmpty() } ?: return all
        return all.filter { it.title.contains(filter, ignoreCase = true) || it.id.contains(filter, ignoreCase = true) }
    }

    private suspend fun fetchBooksPage(
        page: Int,
        ordering: String,
        theme: String?,
        author: String?,
        title: String,
    ): FeedPage {
        val requestedOffset = pageOffset(page, PAGE_SIZE)
        val params = buildList {
            add("ordering" to ordering)
            add("limit" to PAGE_SIZE.toString())
            add("offset" to requestedOffset.toString())
            if (!theme.isNullOrBlank()) add("theme" to theme)
            if (!author.isNullOrBlank()) add("author" to author)
        }
        val results = api.request("books", params)
        val items = results.safeArray("list").orEmpty().mapNotNull { (it as? JsonObject)?.let(CopynovelParsers::parseBookSummary) }
        val total = results.safeInt("total") ?: 0
        val offset = results.safeInt("offset")?.toLong() ?: requestedOffset
        return offsetFeedPage(items, page, offset, total, title)
    }

    private suspend fun searchBooks(query: String, page: Int, scope: SearchScope, sort: FeedSort): FeedPage {
        val offset = pageOffset(page, PAGE_SIZE)
        val ordering = if (sort == FeedSort.NEWEST) "-datetime_updated" else "-popular"
        if (scope == SearchScope.AUTHOR) return fetchBooksPage(page, ordering, theme = null, author = query, title = query)
        val resolvedTheme = if (scope == SearchScope.TAG) CopynovelDescriptor.resolveThemeSlug(query) else null
        if (resolvedTheme != null) return fetchBooksPage(page, ordering, theme = resolvedTheme, author = null, title = query)
        val results = api.request(
            "search/books",
            listOf("q" to query, "q_type" to "", "limit" to PAGE_SIZE.toString(), "offset" to offset.toString()),
        )
        val items = results.safeArray("list").orEmpty().mapNotNull { (it as? JsonObject)?.let(CopynovelParsers::parseBookSummary) }
        val total = results.safeInt("total") ?: 0
        val resolvedOffset = results.safeInt("offset")?.toLong() ?: offset
        return offsetFeedPage(items, page, resolvedOffset, total, query)
    }

    private suspend fun fetchAllThemes(): List<DirectoryEntry> {
        val out = mutableListOf<DirectoryEntry>()
        var offset = 0
        while (true) {
            val results = api.request("theme/book/count", listOf("free_type" to "1", "limit" to "500", "offset" to offset.toString()))
            val list = results.safeArray("list").orEmpty()
            list.forEach { el ->
                val obj = el as? JsonObject ?: return@forEach
                val slug = obj.safeString("path_word").takeIf { it.isNotEmpty() } ?: return@forEach
                val name = HtmlUrlCleaner.cleanText(obj.safeString("name")).ifBlank { slug }
                out += DirectoryEntry(
                    siteId = SiteId.COPYNOVEL,
                    id = slug,
                    title = name,
                    url = "${CopynovelDescriptor.BASE_URL}/books?theme=$slug",
                    kind = SearchScope.TAG,
                    itemCount = obj.safeInt("count"),
                )
            }
            val total = results.safeInt("total") ?: 0
            val respOffset = results.safeInt("offset") ?: offset
            val next = respOffset + list.size
            if (list.isEmpty() || next >= total || next <= offset) break
            offset = next
        }
        return out
    }

    private companion object {
        private const val PAGE_SIZE = 18
        private const val THEMES_CACHE_TTL_MS = 30 * 60 * 1_000L
    }
}
