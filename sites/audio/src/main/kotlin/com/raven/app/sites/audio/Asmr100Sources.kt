package com.raven.app.sites.audio

import com.raven.app.core.common.RustParsers
import com.raven.app.core.common.log.RavenLog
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
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.sitespi.DirectorySource
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.progressiveHomeFeed
import com.raven.app.core.sitespi.suspendRunCatching
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.last
import java.util.Locale

/** Home-feed section request shared by every ASMR100 home shelf (keeps `loadHome` compact). */
private fun asmrHomeRequest(
    section: String,
    sort: FeedSort,
    language: ComicLanguage,
    category: String? = null,
): FeedRequest = FeedRequest(
    siteId = Asmr100QueryBuilder.SITE_ID,
    section = section,
    category = category,
    sort = sort,
    language = language,
)

private class AsmrOptionalShelves(
    val popularPair: Pair<FeedPage, FeedRequest>?,
    val recommendPage: FeedPage?,
    val subtitledPage: FeedPage?,
    val topRatedPage: FeedPage?,
)

internal fun asmrFeedSource(plugin: Asmr100SitePlugin): FeedSource = object : FeedSource {
    private suspend fun loadOptionalShelf(request: FeedRequest): FeedPage? =
        suspendRunCatching { loadFeed(request) }
            .onFailure {
                RavenLog.w(plugin.id.value, "可选首页栏目 ${request.section} 加载失败: ${it.javaClass.simpleName}")
            }
            .getOrNull()

    override suspend fun loadHome(language: ComicLanguage): HomeFeed = homeUpdates(language).last()

    override fun homeUpdates(
        language: ComicLanguage,
        mediaKind: com.raven.app.core.model.MediaKind?,
    ): Flow<HomeFeed> {
        val latestRequest =
            asmrHomeRequest(Asmr100QueryBuilder.SECTION_LATEST, FeedSort.NEWEST, language)
        val popularRequest =
            asmrHomeRequest(Asmr100QueryBuilder.SECTION_POPULAR, FeedSort.POPULAR, language)
        val recommenderRequest =
            asmrHomeRequest(Asmr100QueryBuilder.SECTION_RECOMMENDER, FeedSort.TRENDING, language)
        val recommendRequest =
            asmrHomeRequest(Asmr100QueryBuilder.SECTION_RECOMMEND, FeedSort.TRENDING, language)
        val subtitledRequest = asmrHomeRequest(
            section = Asmr100QueryBuilder.SECTION_SUBTITLED,
            sort = FeedSort.POPULAR,
            language = language,
            category = Asmr100QueryBuilder.SECTION_SUBTITLED,
        )
        val topRatedRequest =
            asmrHomeRequest(Asmr100QueryBuilder.SECTION_TOP_RATED, FeedSort.RATING, language)

        return progressiveHomeFeed(
            concurrent = true,
            loadPrimary = { loadFeed(latestRequest) },
            loadSecondary = {
                coroutineScope {
                    val popularDeferred = async {
                        loadOptionalShelf(recommenderRequest)
                            ?.takeIf { it.items.isNotEmpty() }
                            ?.let { it to recommenderRequest }
                            ?: loadOptionalShelf(popularRequest)?.let { it to popularRequest }
                    }
                    val recommendDeferred = async { loadOptionalShelf(recommendRequest) }
                    val subtitledDeferred = async { loadOptionalShelf(subtitledRequest) }
                    val topRatedDeferred = async { loadOptionalShelf(topRatedRequest) }
                    AsmrOptionalShelves(
                        popularPair = popularDeferred.await(),
                        recommendPage = recommendDeferred.await(),
                        subtitledPage = subtitledDeferred.await(),
                        topRatedPage = topRatedDeferred.await(),
                    )
                }
            },
            assemble = assemble@{ latestPage, optional ->
                val popularPage = optional?.popularPair?.first
                val popularSeeAll = optional?.popularPair?.second ?: popularRequest
                val recommendPage = optional?.recommendPage
                val subtitledPage = optional?.subtitledPage
                val topRatedPage = optional?.topRatedPage

                if (RustParsers.available) {
                    nativeHome(
                        listOf(popularPage, recommendPage, subtitledPage, topRatedPage, latestPage),
                        listOf(popularSeeAll, recommendRequest, subtitledRequest, topRatedRequest, latestRequest),
                    )?.let { return@assemble it }
                }

                val distinctRecommendPage = recommendPage?.takeIf { rec ->
                    rec.items.isNotEmpty() &&
                        (
                            popularPage == null ||
                                popularPage.items.isEmpty() ||
                                rec.items.take(3).map { it.id } != popularPage.items.take(3).map { it.id }
                            )
                }

                val sections = buildList {
                    if (popularPage != null && popularPage.items.isNotEmpty()) {
                        add(
                            FeedSection(
                                id = "top-popular",
                                title = if (popularSeeAll.section == Asmr100QueryBuilder.SECTION_RECOMMENDER) {
                                    "热门作品"
                                } else {
                                    "人气音声"
                                },
                                items = popularPage.items.take(10),
                                seeAllRequest = popularSeeAll,
                                isRanked = true,
                            ),
                        )
                    }
                    if (distinctRecommendPage != null) {
                        add(
                            FeedSection(
                                id = "recommended",
                                title = "推荐作品",
                                subtitle = "个性化推荐音声",
                                items = distinctRecommendPage.items.take(10),
                                seeAllRequest = recommendRequest,
                            ),
                        )
                    }
                    if (subtitledPage != null && subtitledPage.items.isNotEmpty()) {
                        add(
                            FeedSection(
                                id = "subtitled",
                                title = "带字幕精选",
                                subtitle = "含 LRC / VTT 字幕",
                                items = subtitledPage.items.take(10),
                                seeAllRequest = subtitledRequest,
                            ),
                        )
                    }
                    if (topRatedPage != null && topRatedPage.items.isNotEmpty()) {
                        add(
                            FeedSection(
                                id = "top-rated",
                                title = "高分精选",
                                items = topRatedPage.items.take(10),
                                seeAllRequest = topRatedRequest,
                                isRanked = true,
                            ),
                        )
                    }
                    if (latestPage.items.isNotEmpty()) {
                        add(
                            FeedSection(
                                id = "latest",
                                title = "最新音声",
                                items = latestPage.items,
                                seeAllRequest = latestRequest,
                            ),
                        )
                    }
                }

                val heroCandidates = buildList {
                    popularPage?.items?.let(::addAll)
                    recommendPage?.items?.let(::addAll)
                    subtitledPage?.items?.let(::addAll)
                    addAll(latestPage.items)
                }.distinctBy { it.id }.take(6)

                HomeFeed(
                    siteId = Asmr100SitePlugin.SITE_ID,
                    heroItems = heroCandidates,
                    sections = sections,
                    primaryFeedPage = latestPage,
                    fromCache = latestPage.fromCache,
                    primaryFeedRequest = latestRequest,
                )
            },
        )
    }

    override suspend fun loadFeed(request: FeedRequest): FeedPage = plugin.executeFeed(request)

    override fun supportedSorts(request: FeedRequest): List<FeedSort> = when {
        (
            request.section == Asmr100QueryBuilder.SECTION_RECOMMENDER ||
                request.section == Asmr100QueryBuilder.SECTION_RECOMMEND
            ) && request.query.isNullOrBlank() ->
            listOf(FeedSort.TRENDING)
        !request.query.isNullOrBlank() -> Asmr100QueryBuilder.SUPPORTED_SEARCH_SORTS
        else -> plugin.descriptor.feedSorts
    }
}

internal fun asmrSearchSource(plugin: Asmr100SitePlugin): SearchSource = object : SearchSource {
    override val searchQueryProfile = SearchQueryProfile(enabled = true, scriptHint = SearchScriptHint.JAPANESE)
    override suspend fun search(request: FeedRequest): FeedPage =
        plugin.executeFeed(request, allowTagExclusions = supportsExcludeTags(request.scope))

    override val supportedScopes: Set<SearchScope> = setOf(
        SearchScope.ALL,
        SearchScope.TAG,
        SearchScope.AUTHOR,
    )

    override val supportedFilters: Set<AdvancedFilterField> = plugin.descriptor.supportedFilters

    override val supportsExcludeTags: Boolean = true

    override fun supportedSearchSorts(scope: SearchScope): List<FeedSort> =
        Asmr100QueryBuilder.SUPPORTED_SEARCH_SORTS
}

internal fun asmrDirectorySource(plugin: Asmr100SitePlugin): DirectorySource = object : DirectorySource {
    override suspend fun loadDirectory(
        section: String,
        page: Int,
        query: String?,
    ): List<DirectoryEntry> {
        val normalizedSection = section.trim().lowercase(Locale.ROOT)
            .ifBlank { Asmr100QueryBuilder.DIR_TAGS }
        val allEntries = plugin.loadAllDirectoryEntries(normalizedSection)
        val needle = query?.trim()?.lowercase(Locale.ROOT).orEmpty()
        val pageSize = Asmr100QueryBuilder.DIRECTORY_PAGE_SIZE
        if (needle.isNotEmpty()) {
            // The complete directory, including localized aliases, can exceed the 2 MiB packet limit.
            val writeDirectory: RustParsers.Packet.() -> Unit = {
                int(page)
                int(pageSize)
                text(needle)
                int(allEntries.size)
                allEntries.forEach {
                    text(it.title)
                    text(it.id)
                    text(it.subtitle)
                }
            }
            RustParsers.request(36, writeDirectory) { indices(allEntries.size).map(allEntries::get) }
                ?.let { return it }
            check(RustParsers.available && RustParsers.encodePacket(writeDirectory) == null) {
                "Rust op 36 unavailable"
            }
        }
        val filtered = if (needle.isEmpty()) {
            allEntries
        } else {
            allEntries.filter { entry ->
                entry.title.lowercase(Locale.ROOT).contains(needle) ||
                    entry.id.lowercase(Locale.ROOT).contains(needle) ||
                    entry.subtitle.lowercase(Locale.ROOT).contains(needle)
            }
        }
        val safePage = page.coerceAtLeast(1)
        val fromIndexLong = (safePage.toLong() - 1L) * pageSize
        if (fromIndexLong >= filtered.size) return emptyList()
        val fromIndex = fromIndexLong.toInt()
        val toIndex = (fromIndex + pageSize).coerceAtMost(filtered.size)
        return filtered.subList(fromIndex, toIndex)
    }

    override fun directorySections(): List<SiteSectionSpec> =
        plugin.descriptor.sections.filter { it.isDirectory }
}

internal fun nativeHome(pages: List<FeedPage?>, requests: List<FeedRequest>): HomeFeed? {
    val latest = requireNotNull(pages.last())
    fun items(group: Int) = requireNotNull(pages.getOrNull(group)).items
    return RustParsers.request(35, {
        flag(requests.first().section == Asmr100QueryBuilder.SECTION_RECOMMENDER)
        pages.forEach { page ->
            val list = page?.items.orEmpty()
            int(list.size)
            list.forEach { text(it.id) }
        }
    }) {
        val heroes = List(int().also { require(it in 0..6) }) {
            requireNotNull(items(int()).getOrNull(int()))
        }
        val rows = buildList {
            while (hasRemaining()) {
                val group = int()
                val entries = items(group)
                add(FeedSection(
                    id = text(), title = text(), subtitle = text(), isRanked = flag(),
                    items = entries.take(int().also { require(it in 1..entries.size) }),
                    seeAllRequest = requests[group],
                ))
            }
        }
        HomeFeed(Asmr100SitePlugin.SITE_ID, heroes, rows, latest, latest.fromCache, requests.last())
    }
}
