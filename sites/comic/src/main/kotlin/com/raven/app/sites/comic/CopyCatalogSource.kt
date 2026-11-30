package com.raven.app.sites.comic

import com.raven.app.core.model.AdvancedFilterField
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.CommentItem
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSection
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.HomeFeed
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.LruCache
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.SeriesSource
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/** CopyManga work metadata, chapter lists and browse surfaces shared by both API transports. */
internal class CopyCatalogSource(
    private val descriptor: SiteDescriptor,
    clockMs: () -> Long,
    private val apiCopyOrHot: suspend (String, List<Pair<String, String>>) -> JsonObject,
) : FeedSource, SearchSource, SeriesSource {
    private val detailCache = LruCache<String, JsonObject>(
        maxEntries = 64,
        ttlMs = DETAIL_CACHE_TTL_MS,
        clockMs = clockMs,
    )
    private val chapterListCache = LruCache<String, List<CopyHotApiSupport.ChapterEntry>>(
        maxEntries = 64,
        ttlMs = DETAIL_CACHE_TTL_MS,
        clockMs = clockMs,
    )
    override suspend fun loadHome(language: ComicLanguage): HomeFeed {
        val homeData = runCatching {
            apiCopyOrHot("h5/homeIndex2", listOf("platform" to "3"))
        }.onFailure { if (it is CancellationException) throw it }.getOrNull()

        if (homeData != null) {
            val banners = homeData.safeArray("banners").orEmpty().mapNotNull { el ->
                val obj = el as? JsonObject ?: return@mapNotNull null
                val comic = obj.safeObject("comic") ?: return@mapNotNull null
                CopyHotApiSupport.parseComicSummary(comic, SiteId.MANGACOPY, descriptor.baseUrl)
            }
            val recs = parseSummaryList(homeData.safeObject("recComics")?.safeArray("list"))
            val rankDay = parseSummaryList(homeData.safeObject("rankDayComics")?.safeArray("list"))
            val newest = parseSummaryList(homeData.safeObject("newComics")?.safeArray("list"))
            val finished = parseSummaryList(homeData.safeObject("finishComics")?.safeArray("list"))

            val sections = buildList {
                if (recs.isNotEmpty()) {
                    add(
                        FeedSection(
                            id = "recs",
                            title = "推荐漫画",
                            items = recs,
                            seeAllRequest = FeedRequest(siteId = SiteId.MANGACOPY, section = "recs"),
                        ),
                    )
                }
                if (rankDay.isNotEmpty()) {
                    add(
                        FeedSection(
                            id = "rank_day",
                            title = "日榜热门",
                            items = rankDay,
                            seeAllRequest = FeedRequest(siteId = SiteId.MANGACOPY, section = "rank_day"),
                            isRanked = true,
                        ),
                    )
                }
                if (newest.isNotEmpty()) {
                    add(
                        FeedSection(
                            id = "latest",
                            title = "最近更新",
                            items = newest,
                            seeAllRequest = FeedRequest(siteId = SiteId.MANGACOPY, section = "latest"),
                        ),
                    )
                }
                if (finished.isNotEmpty()) {
                    add(
                        FeedSection(
                            id = "finish",
                            title = "已完结",
                            items = finished,
                            seeAllRequest = FeedRequest(siteId = SiteId.MANGACOPY, section = "finish"),
                        ),
                    )
                }
            }
            val primary = loadFeed(FeedRequest(siteId = SiteId.MANGACOPY, section = "latest", page = 1))
            return HomeFeed(
                siteId = SiteId.MANGACOPY,
                heroItems = banners.ifEmpty { recs.take(6) },
                sections = sections,
                primaryFeedPage = primary,
            )
        }

        val page = loadFeed(FeedRequest(siteId = SiteId.MANGACOPY, section = "latest", page = 1))
        return HomeFeed(siteId = SiteId.MANGACOPY, primaryFeedPage = page)
    }

    override suspend fun loadFeed(request: FeedRequest): FeedPage {
        val page = request.page.coerceAtLeast(1)
        val query = request.query?.trim().orEmpty()
        if (query.isNotEmpty()) {
            return searchComics(query, page, request.scope, request.sort)
        }
        val section = request.section?.trim()?.lowercase().orEmpty()
        if (section == "chapters") {
            val pathWord = request.category?.trim()?.takeIf { it.isNotBlank() }
                ?: throw SiteException.ParseError("章节请求缺少作品编号", siteId = SiteId.MANGACOPY)
            return loadChapterFeed(pathWord)
        }

        return when (section) {
            "recs" -> loadRecsFeed(page)
            "rank_day", "rank_week", "rank_month", "rank_total" -> loadRankFeed(section, page)
            "finish" -> loadComicsFeed(
                page = page,
                ordering = if (request.sort == FeedSort.POPULAR) "-popular" else "-datetime_updated",
                theme = CopyHotApiSupport.resolveThemeSlug(request.category ?: request.advancedFilters.category),
                top = "finish",
                title = "已完结",
            )
            else -> {
                val theme = section.removePrefix("theme_").takeIf { section.startsWith("theme_") }
                    ?: CopyHotApiSupport.resolveThemeSlug(request.category ?: request.advancedFilters.category)
                val ordering = if (section == "popular" || request.sort == FeedSort.POPULAR) {
                    "-popular"
                } else {
                    "-datetime_updated"
                }
                val title = when {
                    theme != null -> CopyHotApiSupport.THEMES.firstOrNull { it.first == theme }?.second ?: theme
                    ordering == "-popular" -> "人气"
                    else -> "最近更新"
                }
                loadComicsFeed(
                    page = page,
                    ordering = ordering,
                    theme = theme,
                    top = null,
                    title = title,
                )
            }
        }
    }

    override fun supportedSorts(request: FeedRequest): List<FeedSort> = when {
        request.section.equals("chapters", ignoreCase = true) -> emptyList()
        request.section?.startsWith("rank_") == true || request.section == "recs" -> listOf(FeedSort.POPULAR)
        !request.query.isNullOrBlank() -> supportedSearchSorts(request.scope)
        else -> listOf(FeedSort.NEWEST, FeedSort.POPULAR)
    }

    override suspend fun loadChapters(seriesId: String): List<MediaItem> {
        return loadChapterFeed(seriesId.trim(), forceRefresh = true).items
    }

    override suspend fun search(request: FeedRequest): FeedPage {
        val query = request.query?.trim().orEmpty()
        if (query.isEmpty()) {
            throw SiteException.ParseError("拷贝漫画搜索关键词不能为空", siteId = SiteId.MANGACOPY)
        }
        return searchComics(query, request.page.coerceAtLeast(1), request.scope, request.sort)
    }

    override val supportedScopes: Set<SearchScope> = setOf(SearchScope.ALL, SearchScope.TAG, SearchScope.AUTHOR)

    override val supportedFilters: Set<AdvancedFilterField> = setOf(AdvancedFilterField.CATEGORY)

    override fun supportedSearchSorts(scope: SearchScope): List<FeedSort> = when (scope) {
        SearchScope.AUTHOR, SearchScope.TAG -> listOf(FeedSort.POPULAR, FeedSort.NEWEST)
        else -> listOf(FeedSort.RELEVANCE)
    }

    private suspend fun loadComicsFeed(
        page: Int,
        ordering: String,
        theme: String?,
        top: String?,
        title: String,
    ): FeedPage {
        val params = buildList {
            add("free_type" to "1")
            add("ordering" to ordering)
            add("limit" to PAGE_SIZE.toString())
            add("offset" to ((page - 1) * PAGE_SIZE).toString())
            add("platform" to "3")
            if (!theme.isNullOrBlank()) add("theme" to theme)
            if (!top.isNullOrBlank()) add("top" to top)
        }
        val results = apiCopyOrHot("comics", params)
        val items = parseSummaryList(results.safeArray("list"))
        if (items.isEmpty()) {
            throw SiteException.ParseError("拷贝漫画列表结构不可识别", siteId = SiteId.MANGACOPY)
        }
        val total = results.safeInt("total") ?: 0
        val offset = results.safeInt("offset") ?: ((page - 1) * PAGE_SIZE)
        return FeedPage(
            items = items,
            hasMore = offset + items.size < total,
            nextPage = if (offset + items.size < total) page + 1 else null,
            totalCount = total,
            title = title,
        )
    }

    private suspend fun loadRecsFeed(page: Int): FeedPage {
        val offset = (page - 1) * PAGE_SIZE
        val results = apiCopyOrHot(
            "recs",
            listOf(
                "pos" to "3200102",
                "limit" to PAGE_SIZE.toString(),
                "offset" to offset.toString(),
                "platform" to "3",
            ),
        )
        val items = parseSummaryList(results.safeArray("list"))
        val total = results.safeInt("total") ?: items.size
        return FeedPage(
            items = items,
            hasMore = offset + items.size < total && items.isNotEmpty(),
            nextPage = if (offset + items.size < total && items.isNotEmpty()) page + 1 else null,
            totalCount = total,
            title = "推荐漫画",
        )
    }

    private suspend fun loadRankFeed(section: String, page: Int): FeedPage {
        val dateType = when (section) {
            "rank_week" -> "week"
            "rank_month" -> "month"
            "rank_total" -> "total"
            else -> "day"
        }
        val title = when (dateType) {
            "week" -> "周榜"
            "month" -> "月榜"
            "total" -> "总榜"
            else -> "日榜"
        }
        val offset = (page - 1) * PAGE_SIZE
        val results = apiCopyOrHot(
            "ranks",
            listOf(
                "type" to "1",
                "date_type" to dateType,
                "audience_type" to "male",
                "limit" to PAGE_SIZE.toString(),
                "offset" to offset.toString(),
                "platform" to "3",
            ),
        )
        val items = parseSummaryList(results.safeArray("list"))
        val total = results.safeInt("total") ?: items.size
        return FeedPage(
            items = items,
            hasMore = offset + items.size < total && items.isNotEmpty(),
            nextPage = if (offset + items.size < total && items.isNotEmpty()) page + 1 else null,
            totalCount = total,
            title = title,
        )
    }

    private suspend fun searchComics(
        query: String,
        page: Int,
        scope: SearchScope,
        sort: FeedSort = FeedSort.DEFAULT,
    ): FeedPage {
        val offset = (page - 1) * PAGE_SIZE
        val ordering = if (sort == FeedSort.NEWEST) "-datetime_updated" else "-popular"
        val resolvedTheme = if (scope == SearchScope.TAG) CopyHotApiSupport.resolveThemeSlug(query) else null
        val results = when {
            scope == SearchScope.AUTHOR -> apiCopyOrHot(
                "comics",
                listOf(
                    "free_type" to "1",
                    "ordering" to ordering,
                    "author" to query,
                    "limit" to PAGE_SIZE.toString(),
                    "offset" to offset.toString(),
                    "platform" to "3",
                ),
            )
            resolvedTheme != null -> apiCopyOrHot(
                "comics",
                listOf(
                    "free_type" to "1",
                    "ordering" to ordering,
                    "theme" to resolvedTheme,
                    "limit" to PAGE_SIZE.toString(),
                    "offset" to offset.toString(),
                    "platform" to "3",
                ),
            )
            else -> apiCopyOrHot(
                "search/comic",
                listOf(
                    "platform" to "3",
                    "q" to query,
                    "q_type" to "",
                    "free_type" to "1",
                    "limit" to PAGE_SIZE.toString(),
                    "offset" to offset.toString(),
                ),
            )
        }
        val items = parseSummaryList(results.safeArray("list"))
        val total = results.safeInt("total") ?: 0
        val resolvedOffset = results.safeInt("offset") ?: offset
        return FeedPage(
            items = items,
            hasMore = resolvedOffset + items.size < total,
            nextPage = if (resolvedOffset + items.size < total) page + 1 else null,
            totalCount = total,
            title = query,
        )
    }

    suspend fun fetchComments(comicUuid: String): List<CommentItem> =
        runCatching {
            val results = apiCopyOrHot(
                "comments",
                listOf(
                    "comic_id" to comicUuid,
                    "limit" to "20",
                    "offset" to "0",
                    "platform" to "3",
                ),
            )
            CopyHotApiSupport.parseComments(results)
        }.onFailure { if (it is CancellationException) throw it }.getOrDefault(emptyList())

    suspend fun fetchComicDetailResults(pathWord: String): JsonObject =
        detailCache.getOrPutSuspend(pathWord) {
            apiCopyOrHot("comic2/$pathWord", listOf("platform" to "3"))
        }

    suspend fun loadChapters(
        pathWord: String,
        groups: JsonObject?,
        throwIfAllFailed: Boolean = true,
        forceRefresh: Boolean = false,
    ): List<CopyHotApiSupport.ChapterEntry> {
        if (!forceRefresh) {
            chapterListCache.get(pathWord)?.let { return it }
        }
        val groupPairs = groups?.values?.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val gPath = obj.safeString("path_word").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val gName = obj.safeString("name")
            gPath to gName
        }.orEmpty().ifEmpty { listOf("default" to "") }

        val collected = LinkedHashMap<String, CopyHotApiSupport.ChapterEntry>()
        var succeededGroups = 0
        var firstError: Throwable? = null
        // True when a group stopped early because of a network/parse failure instead of reaching its
        // last page. A partial prefix must never be presented (or cached) as the full chapter list.
        var paginationTruncated = false

        for ((groupPath, groupName) in groupPairs) {
            var offset = 0
            var groupSucceeded = false
            var groupComplete = false
            var pageCount = 0
            while (pageCount < MAX_CHAPTER_PAGES) {
                pageCount++
                val results = try {
                    apiCopyOrHot(
                        "comic/$pathWord/group/$groupPath/chapters",
                        listOf(
                            "limit" to CHAPTER_PAGE_SIZE.toString(),
                            "offset" to offset.toString(),
                            "platform" to "3",
                        ),
                    )
                } catch (ce: CancellationException) {
                    throw ce
                } catch (error: Throwable) {
                    if (firstError == null) firstError = error
                    break
                }
                groupSucceeded = true
                val list = results.safeArray("list").orEmpty()
                if (list.isEmpty()) {
                    groupComplete = true
                    break
                }
                list.forEach { element ->
                    val chapter = element as? JsonObject ?: return@forEach
                    val uuid = chapter.safeString("uuid").takeIf { it.isNotBlank() } ?: return@forEach
                    val name = chapter.safeString("name").ifBlank { uuid }
                    val created = chapter.safeString("datetime_created").takeIf { it.isNotBlank() }
                    collected.putIfAbsent(
                        uuid,
                        CopyHotApiSupport.ChapterEntry(
                            uuid = uuid,
                            name = name,
                            groupPathWord = groupPath,
                            groupName = groupName,
                            datetimeCreated = created,
                        ),
                    )
                }
                val total = results.safeInt("total") ?: list.size
                offset += list.size
                if (offset >= total || list.size < CHAPTER_PAGE_SIZE) {
                    groupComplete = true
                    break
                }
            }
            if (groupSucceeded) succeededGroups += 1
            if (!groupComplete) paginationTruncated = true
        }
        if (throwIfAllFailed && succeededGroups == 0 && firstError != null) {
            throw firstError
        }
        val chapters = collected.values.toList()
        // Caching a truncated prefix would make the reader (and the 5-minute cache) treat the
        // remainder as non-existent; report the failure instead so a retry re-fetches it.
        if (paginationTruncated) {
            throw firstError ?: SiteException.ParseError(
                message = "拷贝漫画章节目录未能完整加载，请重试",
                siteId = SiteId.MANGACOPY,
            )
        }
        if (chapters.isNotEmpty()) {
            chapterListCache.put(pathWord, chapters)
        }
        return chapters
    }

    private suspend fun loadChapterFeed(pathWord: String, forceRefresh: Boolean = false): FeedPage {
        val results = fetchComicDetailResults(pathWord)
        val chapters = loadChapters(pathWord, results.safeObject("groups"), throwIfAllFailed = true, forceRefresh = forceRefresh)
        val items = chapters.map { chapter ->
            MediaItem(
                siteId = SiteId.MANGACOPY,
                id = "$pathWord:${chapter.uuid}",
                url = "${descriptor.baseUrl}/comic/$pathWord/chapter/${chapter.uuid}",
                kind = MediaKind.SERIAL_COMIC,
                title = chapter.displayTitle,
                dateLabel = chapter.datetimeCreated,
                extra = mapOf("comicId" to pathWord, "chapterUuid" to chapter.uuid),
            )
        }
        return FeedPage(items = items, title = "全部章节")
    }

    private fun parseSummaryList(array: JsonArray?): List<MediaItem> = array.orEmpty().mapNotNull { entry ->
        (entry as? JsonObject)?.let { CopyHotApiSupport.parseComicSummary(it, SiteId.MANGACOPY, descriptor.baseUrl) }
    }

    private companion object {
        private const val PAGE_SIZE = 30
        private const val CHAPTER_PAGE_SIZE = 100
        private const val MAX_CHAPTER_PAGES = 50
        private const val DETAIL_CACHE_TTL_MS = 5 * 60 * 1_000L
    }
}
