package com.raven.app.sites.novel

import com.raven.app.core.common.SearchQueryProfile
import com.raven.app.core.common.SearchScriptHint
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
import com.raven.app.core.sitespi.progressiveHomeFeed
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.last
import kotlinx.serialization.json.JsonObject
import com.raven.app.core.sitespi.safeString
import com.raven.app.core.sitespi.safeArray

/** CopyManga light novel feed, search, and theme directory source. */
internal class CopynovelCatalogSource(
    private val api: CopynovelApiClient,
    clockMs: () -> Long,
) : FeedSource, SearchSource, DirectorySource {
    override val searchQueryProfile = SearchQueryProfile(enabled = true, scriptHint = SearchScriptHint.ZH_HANS)

    private val themesCache = LruCache<String, List<DirectoryEntry>>(
        maxEntries = 4,
        ttlMs = THEMES_CACHE_TTL_MS,
        clockMs = clockMs,
    )

    override suspend fun loadHome(language: ComicLanguage): HomeFeed = homeUpdates(language).last()

    override fun homeUpdates(
        language: ComicLanguage,
        mediaKind: com.raven.app.core.model.MediaKind?,
    ): Flow<HomeFeed> {
        val latestRequest = FeedRequest(SiteId.COPYNOVEL, section = "latest", sort = FeedSort.NEWEST)
        val popularRequest = FeedRequest(SiteId.COPYNOVEL, section = "popular", sort = FeedSort.POPULAR)
        return progressiveHomeFeed(
            concurrent = true,
            loadPrimary = { fetchBooksPage(1, "-datetime_updated", null, null, "最近更新") },
            loadSecondary = { fetchBooksPage(1, "-popular", null, null, "人气热门") },
            assemble = { latest, popular ->
                val sections = buildList {
                    if (popular != null && popular.items.isNotEmpty()) {
                        add(FeedSection(id = "popular", title = "人气热门", items = popular.items, seeAllRequest = popularRequest))
                    }
                    if (latest.items.isNotEmpty()) {
                        add(FeedSection(id = "latest", title = "最近更新", items = latest.items, seeAllRequest = latestRequest))
                    }
                }
                HomeFeed(
                    siteId = SiteId.COPYNOVEL,
                    heroItems = popular?.items?.take(5).orEmpty().ifEmpty { latest.items.take(5) },
                    sections = sections,
                    primaryFeedPage = latest,
                    primaryFeedRequest = latestRequest,
                )
            },
        )
    }

    override suspend fun loadFeed(request: FeedRequest): FeedPage {
        val page = request.page.coerceAtLeast(1)
        val query = request.query?.trim().orEmpty()
        val category = categoryRaw(request)
        if (query.isNotEmpty()) return searchBooks(query, page, request.scope, request.sort, category)

        val section = request.section?.trim()?.lowercase().orEmpty()
        val sectionTheme = section.removePrefix("theme_").takeIf { section.startsWith("theme_") }
        val theme = sectionTheme ?: resolveTheme(category)
        val ordering = if (section == "popular" || request.sort == FeedSort.POPULAR) {
            "-popular"
        } else {
            "-datetime_updated"
        }
        val title = when {
            theme != null -> themeTitle(theme, category)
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
        val page = request.page.coerceAtLeast(1)
        val category = categoryRaw(request)
        if (query.isEmpty()) {
            val theme = resolveTheme(category)
                ?: throw SiteException.ParseError("拷贝轻小说搜索关键词不能为空", siteId = SiteId.COPYNOVEL)
            return fetchBooksPage(page, orderingFor(request.sort), theme = theme, author = null, title = themeTitle(theme, category))
        }
        return searchBooks(query, page, request.scope, request.sort, category)
    }

    override fun loadedOnly(section: String): Boolean =
        section.trim().equals("themes", ignoreCase = true)

    override fun directorySections(): List<SiteSectionSpec> = listOf(CopynovelDescriptor.THEMES_SECTION)

    override suspend fun loadDirectory(section: String, page: Int, query: String?): List<DirectoryEntry> {
        if (page > 1) return emptyList()
        val all = loadThemes()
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

    private suspend fun searchBooks(
        query: String,
        page: Int,
        scope: SearchScope,
        sort: FeedSort,
        categoryRaw: String?,
    ): FeedPage {
        val ordering = orderingFor(sort)
        val categoryTheme = resolveTheme(categoryRaw)
        if (scope == SearchScope.AUTHOR) {
            val authorPage = fetchBooksPage(page, ordering, theme = categoryTheme, author = query, title = query)
            if (authorPage.items.isNotEmpty() || (authorPage.totalCount ?: 0) > 0) {
                return applyCategoryFilter(authorPage, categoryTheme, categoryRaw)
            }
            val qTypePage = searchBooksEndpoint(query, page, qType = "author", title = query, categoryTheme, categoryRaw)
            if (qTypePage.items.isNotEmpty() || (qTypePage.totalCount ?: 0) > 0) return qTypePage
            return searchBooksEndpoint(query, page, qType = "", title = query, categoryTheme, categoryRaw)
        }
        if (scope == SearchScope.TAG) {
            val resolvedTheme = resolveTheme(query)
            if (resolvedTheme != null) {
                val themePage = fetchBooksPage(page, ordering, theme = resolvedTheme, author = null, title = query)
                if (themePage.items.isNotEmpty() || (themePage.totalCount ?: 0) > 0) {
                    return applyCategoryFilter(themePage, categoryTheme, categoryRaw)
                }
            }
        }
        return searchBooksEndpoint(query, page, qType = "", title = query, categoryTheme, categoryRaw)
    }

    private suspend fun searchBooksEndpoint(
        query: String,
        page: Int,
        qType: String,
        title: String,
        categoryTheme: String?,
        categoryRaw: String?,
    ): FeedPage {
        val offset = pageOffset(page, PAGE_SIZE)
        val params = buildList {
            add("q" to query)
            add("q_type" to qType)
            if (!categoryTheme.isNullOrBlank()) add("theme" to categoryTheme)
            add("limit" to PAGE_SIZE.toString())
            add("offset" to offset.toString())
        }
        val results = api.request("search/books", params)
        val items = results.safeArray("list").orEmpty().mapNotNull { (it as? JsonObject)?.let(CopynovelParsers::parseBookSummary) }
        val total = results.safeInt("total") ?: 0
        val resolvedOffset = results.safeInt("offset")?.toLong() ?: offset
        val pageResult = offsetFeedPage(items, page, resolvedOffset, total, title)
        return applyCategoryFilter(pageResult, categoryTheme, categoryRaw)
    }

    private fun applyCategoryFilter(page: FeedPage, theme: String?, rawCategory: String?): FeedPage {
        if (theme.isNullOrBlank() && rawCategory.isNullOrBlank()) return page
        val keys = listOfNotNull(theme, rawCategory?.trim()?.removePrefix("theme_"))
            .filter { it.isNotBlank() }
        if (keys.isEmpty()) return page
        val filtered = page.items.filter { item ->
            item.tags.any { tag ->
                keys.any { key -> tag.slug.equals(key, ignoreCase = true) || tag.label.equals(key, ignoreCase = true) }
            }
        }
        return page.copy(items = filtered)
    }

    private suspend fun loadThemes(): List<DirectoryEntry> =
        themesCache.getOrPutSuspend("themes") { fetchAllThemes() }

    private suspend fun resolveTheme(raw: String?): String? {
        val cleaned = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        CopynovelDescriptor.resolveThemeSlug(cleaned)?.let { return it }
        val dynamicThemes = loadThemes().map { it.id to it.title }
        return CopynovelDescriptor.resolveThemeSlug(cleaned, dynamicThemes)
    }

    private suspend fun themeTitle(slug: String, fallback: String?): String =
        CopynovelDescriptor.THEMES.firstOrNull { it.first == slug }?.second
            ?: themesCache.get("themes")?.firstOrNull { it.id == slug }?.title
            ?: fallback?.trim()?.takeIf { it.isNotEmpty() }
            ?: slug

    private fun categoryRaw(request: FeedRequest): String? =
        request.category?.trim()?.takeIf { it.isNotEmpty() }
            ?: request.advancedFilters.category?.trim()?.takeIf { it.isNotEmpty() }

    private fun orderingFor(sort: FeedSort): String =
        if (sort == FeedSort.NEWEST) "-datetime_updated" else "-popular"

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
