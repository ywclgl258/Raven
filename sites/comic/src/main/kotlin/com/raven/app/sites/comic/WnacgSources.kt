package com.raven.app.sites.comic

import com.raven.app.core.model.AdvancedFilterField
import com.raven.app.core.common.SearchQueryProfile
import com.raven.app.core.common.SearchScriptHint
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSection
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.HomeFeed
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.progressiveHomeFeed
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.last

internal fun wnacgFeedSource(plugin: WnacgSitePlugin): FeedSource = object : FeedSource {
    override suspend fun loadHome(language: ComicLanguage): HomeFeed = homeUpdates(language).last()

    override fun homeUpdates(
        language: ComicLanguage,
        mediaKind: com.raven.app.core.model.MediaKind?,
    ): Flow<HomeFeed> {
        val latestRequest = FeedRequest(siteId = SiteId.WNACG, section = "latest", language = language)
        return progressiveHomeFeed(
            concurrent = true,
            loadPrimary = { loadFeed(latestRequest) },
            loadSecondary = {
                coroutineScope {
                    val doujinshiDeferred = if (language == ComicLanguage.ALL) {
                        async {
                            runCatching {
                                loadFeed(FeedRequest(siteId = SiteId.WNACG, section = "5", category = "5", language = language, page = 1))
                            }.onFailure { if (it is CancellationException) throw it }.getOrNull()
                        }
                    } else {
                        null
                    }
                    val tankobonDeferred = async {
                        runCatching {
                            loadFeed(FeedRequest(siteId = SiteId.WNACG, section = "6", category = "6", language = language, page = 1))
                        }.onFailure { if (it is CancellationException) throw it }.getOrNull()
                    }
                    doujinshiDeferred?.await() to tankobonDeferred.await()
                }
            },
            assemble = { page, secondary ->
                val doujinshiItems = if (language == ComicLanguage.ALL) {
                    secondary?.first?.items.orEmpty()
                } else {
                    page.items
                }
                val tankobonItems = secondary?.second?.items.orEmpty()
                val sections = buildList {
                    if (doujinshiItems.isNotEmpty()) {
                        add(
                            FeedSection(
                                id = "5",
                                title = "同人志",
                                items = doujinshiItems,
                                seeAllRequest = FeedRequest(siteId = SiteId.WNACG, section = "5", category = "5", language = language),
                            ),
                        )
                    }
                    if (tankobonItems.isNotEmpty()) {
                        add(
                            FeedSection(
                                id = "6",
                                title = "单行本",
                                items = tankobonItems,
                                seeAllRequest = FeedRequest(siteId = SiteId.WNACG, section = "6", category = "6", language = language),
                            ),
                        )
                    }
                }
                HomeFeed(
                    siteId = SiteId.WNACG,
                    heroItems = page.items.take(6),
                    sections = sections,
                    primaryFeedPage = page,
                    primaryFeedRequest = latestRequest,
                )
            },
        )
    }

    override suspend fun loadFeed(request: FeedRequest): FeedPage = if (request.section == "chapters") {
        FeedPage(items = plugin.seriesSource.loadChapters(request.category.orEmpty()), title = "全部章节")
    } else plugin.executeFeed(request)

    override fun supportedSorts(request: FeedRequest): List<FeedSort> = listOf(FeedSort.NEWEST)
}

internal fun wnacgSearchSource(plugin: WnacgSitePlugin): SearchSource = object : SearchSource {
    override val searchQueryProfile = SearchQueryProfile(enabled = true, scriptHint = SearchScriptHint.ZH_HANT)
    override suspend fun search(request: FeedRequest): FeedPage = plugin.executeFeed(request)

    override val supportedScopes: Set<SearchScope> = setOf(
        SearchScope.ALL,
        SearchScope.TAG,
        SearchScope.AUTHOR,
    )

    override val supportedFilters: Set<AdvancedFilterField> = emptySet()

    override fun supportedSearchSorts(scope: SearchScope): List<FeedSort> = listOf(FeedSort.NEWEST)
}
