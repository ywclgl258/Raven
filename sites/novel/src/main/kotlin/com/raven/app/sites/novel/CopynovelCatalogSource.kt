package com.raven.app.sites.novel

import com.raven.app.core.common.RustParsers
import com.raven.app.core.common.SearchQueryProfile
import com.raven.app.core.common.SearchScriptHint
import com.raven.app.core.common.log.RavenLog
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
import com.raven.app.core.sitespi.safeInt
import com.raven.app.core.sitespi.filterDirectory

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
            concurrent = false,
            loadPrimary = { fetchBooksPage(1, "-datetime_updated", null, "最近更新") },
            loadSecondary = {
                try {
                    fetchBooksPage(1, "-popular", null, "人气热门")
                } catch (error: SiteException.Network) {
                    RavenLog.w("Copynovel", "热门榜网络异常，保留最近更新")
                    null
                }
            },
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
        return fetchBooksPage(page, ordering, theme = theme, title = title)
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
            return fetchBooksPage(page, orderingFor(request.sort), theme = theme, title = themeTitle(theme, category))
        }
        return searchBooks(query, page, request.scope, request.sort, category)
    }

    override fun loadedOnly(section: String): Boolean =
        section.trim().equals("themes", ignoreCase = true)

    override fun directorySections(): List<SiteSectionSpec> = listOf(CopynovelDescriptor.THEMES_SECTION)

    override suspend fun loadDirectory(section: String, page: Int, query: String?): List<DirectoryEntry> {
        if (page > 1) return emptyList()
        // Keep the full cache for saved filters and advance pages using the raw API row count.
        return loadThemes().filter { it.itemCount != 0 }.filterDirectory(query)
    }

    private suspend fun fetchBooksPage(page: Int, ordering: String, theme: String?, title: String): FeedPage {
        val offset = pageOffset(page, PAGE_SIZE)
        val route = catalogPlan(offset, ordering, theme).single()
        return loadBookList(route.path, route.params, page, offset, title)
    }

    private suspend fun loadBookList(
        path: String,
        params: List<Pair<String, String>>,
        page: Int,
        offset: Long,
        title: String,
    ) = api.requestCatalog(path, params, native = { CopynovelParsers.rustBooks(it, page, offset, title) }) { results ->
        val rows = results.safeArray("list")
            ?: throw SiteException.ParseError("拷贝轻小说接口未返回作品列表", siteId = SiteId.COPYNOVEL)
        val items = rows.mapNotNull { (it as? JsonObject)?.let(CopynovelParsers::parseBookSummary) }
        if (rows.isNotEmpty() && items.isEmpty()) {
            throw SiteException.ParseError("拷贝轻小说作品列表结构不可识别", siteId = SiteId.COPYNOVEL)
        }
        val total = results.safeInt("total") ?: 0
        offsetFeedPage(items, page, results.safeInt("offset")?.toLong() ?: offset, total, title)
    }

    private suspend fun searchBooks(
        query: String,
        page: Int,
        scope: SearchScope,
        sort: FeedSort,
        categoryRaw: String?,
    ): FeedPage {
        val theme = resolveTheme(categoryRaw)
        val tag = if (scope == SearchScope.TAG) resolveTheme(query) else null
        val offset = pageOffset(page, PAGE_SIZE)
        val routes = catalogPlan(offset, orderingFor(sort), theme, query, scope, tag)
        for ((index, route) in routes.withIndex()) {
            val result = loadBookList(route.path, route.params, page, offset, query)
            val direct = route.path == "books"
            val last = index == routes.lastIndex
            val selection = RustParsers.request(399, {
                flag(direct)
                flag(last)
                int(result.totalCount ?: 0)
                text(theme.orEmpty())
                text(categoryRaw.orEmpty())
                int(result.items.size)
                result.items.forEach { item ->
                    int(item.tags.size)
                    item.tags.forEach { tag ->
                        text(tag.slug)
                        text(tag.label)
                    }
                }
            }) {
                val accept = flag()
                val selected = indices(result.items.size)
                require((1 until selected.size).all { selected[it - 1] < selected[it] })
                require(!last || accept)
                accept to selected
            }
            if (selection != null) {
                if (!selection.first) continue
                val indices = selection.second
                return if (indices.size == result.items.size) result else result.copy(items = indices.map(result.items::get))
            }
            val filtered = applyCategoryFilter(result, theme, categoryRaw)
            val candidate = if (direct) result else filtered
            if (last || candidate.items.isNotEmpty() || (candidate.totalCount ?: 0) > 0) return filtered
        }
        error("Missing catalog route")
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

    private data class ThemesPage(val items: List<DirectoryEntry>, val nextOffset: Int?)

    private fun themeEntry(slug: String, name: String, count: Int?) = DirectoryEntry(
        siteId = SiteId.COPYNOVEL,
        id = slug,
        title = HtmlUrlCleaner.cleanText(name).ifBlank { slug },
        url = "${CopynovelDescriptor.BASE_URL}/books?theme=$slug",
        kind = SearchScope.TAG,
        itemCount = count,
    )

    private suspend fun fetchAllThemes(): List<DirectoryEntry> = buildList {
        var offset = 0
        while (true) {
            fun nextOffset(start: Int, count: Int, total: Int) =
                (start + count).takeIf { count > 0 && it < total && it > offset }

            val params = listOf("free_type" to "1", "limit" to "500", "offset" to offset.toString())
            val page = api.requestCatalog("theme/book/count", params, native = { body ->
                RustParsers.parseText(362, body) {
                    val total = int()
                    val start = int().takeIf { it >= 0 } ?: offset
                    val size = int()
                    val items = buildList {
                        while (hasRemaining()) add(themeEntry(text(), text(), int().takeIf { it >= 0 }))
                    }
                    ThemesPage(items, nextOffset(start, size, total))
                }
            }) { results ->
                val list = results.safeArray("list")
                    ?: throw SiteException.ParseError("拷贝轻小说接口未返回题材列表", siteId = SiteId.COPYNOVEL)
                val entries = list.mapNotNull { el ->
                    val obj = el as? JsonObject ?: return@mapNotNull null
                    val slug = obj.safeString("path_word").takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                    themeEntry(slug, obj.safeString("name"), obj.safeInt("count"))
                }
                val total = results.safeInt("total") ?: 0
                ThemesPage(entries, nextOffset(results.safeInt("offset") ?: offset, list.size, total))
            }
            addAll(page.items)
            offset = page.nextOffset ?: break
        }
    }

    private companion object {
        private const val THEMES_CACHE_TTL_MS = 30 * 60 * 1_000L
    }
}

private const val PAGE_SIZE = 18
internal data class CopynovelRequest(val path: String, val params: List<Pair<String, String>>)

internal fun nativeCatalogPlan(
    offset: Long,
    ordering: String,
    theme: String?,
    query: String,
    scope: SearchScope,
    tag: String?,
): List<CopynovelRequest>? = RustParsers.request(326, {
    int(PAGE_SIZE)
    long(offset)
    text(ordering)
    text(theme.orEmpty().ifBlank { "" })
    text(query)
    text(scope.name)
    text(tag.orEmpty())
}) {
    buildList<CopynovelRequest> {
        while (hasRemaining()) {
            val path = if (flag()) "search/books" else "books"
            val params = List(count(2 * Int.SIZE_BYTES)) { text() to text() }
            add(CopynovelRequest(path, params))
        }
    }.also { require(it.size in 1..3 && (query.isNotEmpty() || it.size == 1)) }
}

private fun catalogPlan(
    offset: Long,
    ordering: String,
    theme: String?,
    query: String = "",
    scope: SearchScope = SearchScope.ALL,
    tag: String? = null,
): List<CopynovelRequest> {
    nativeCatalogPlan(offset, ordering, theme, query, scope, tag)?.let { return it }
    fun books(category: String?, author: String? = null) = CopynovelRequest("books", buildList {
        add("ordering" to ordering)
        add("limit" to PAGE_SIZE.toString())
        add("offset" to offset.toString())
        if (!category.isNullOrBlank()) add("theme" to category)
        if (!author.isNullOrBlank()) add("author" to author)
    })
    fun search(type: String) = CopynovelRequest("search/books", buildList {
        add("q" to query)
        add("q_type" to type)
        if (!theme.isNullOrBlank()) add("theme" to theme)
        add("limit" to PAGE_SIZE.toString())
        add("offset" to offset.toString())
    })
    return when {
        query.isEmpty() -> listOf(books(theme))
        scope == SearchScope.AUTHOR -> listOf(books(theme, query), search("author"), search(""))
        scope == SearchScope.TAG && tag != null -> listOf(books(tag), search(""))
        else -> listOf(search(""))
    }
}
