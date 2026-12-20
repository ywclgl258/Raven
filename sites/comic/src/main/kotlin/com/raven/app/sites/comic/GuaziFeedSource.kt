package com.raven.app.sites.comic

import com.raven.app.core.common.SearchQueryProfile
import com.raven.app.core.common.SearchScriptHint
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSection
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.HomeFeed
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.SeriesSource
import com.raven.app.core.sitespi.progressiveHomeFeed
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.last
import org.jsoup.Jsoup

/**
 * Feed, search, and chapter-list sources for the 瓜子漫画 plugin.
 */
internal class GuaziFeedSource(

    private val api: GuaziApi,
    private val parser: GuaziParser,
    private val routing: GuaziRouting,
) : FeedSource, SearchSource, SeriesSource {
    override val searchQueryProfile = SearchQueryProfile(enabled = true, scriptHint = SearchScriptHint.ZH_HANT)


    override suspend fun loadChapters(seriesId: String): List<MediaItem> {
        val cleanId = seriesId.trim()
        if (cleanId.isEmpty() || !cleanId.all(Char::isDigit)) {
            throw SiteException.ParseError("无法识别瓜子漫画编号：$seriesId", siteId = SiteId.GUAZIMANHUA)
        }
        return api.buildChapterFeed(cleanId, forSync = true).items
    }

    override suspend fun loadHome(language: ComicLanguage): HomeFeed = homeUpdates(language).last()

    override fun homeUpdates(
        language: ComicLanguage,
        mediaKind: com.raven.app.core.model.MediaKind?,
    ): Flow<HomeFeed> = progressiveHomeFeed(
        concurrent = false,
        loadPrimary = { loadFeed(FeedRequest(siteId = SiteId.GUAZIMANHUA, section = "latest", page = 1)) },
        loadSecondary = {
            runCatching {
                loadFeed(
                    FeedRequest(
                        siteId = SiteId.GUAZIMANHUA,
                        section = "popular",
                        sort = FeedSort.POPULAR,
                        page = 1,
                    ),
                )
            }.onFailure { if (it is CancellationException) throw it }.getOrNull()
        },
        assemble = { page, popular ->
            val sections = buildList {
                if (popular != null && popular.items.isNotEmpty()) {
                    add(
                        FeedSection(
                            id = "popular",
                            title = "人气榜",
                            items = popular.items,
                            seeAllRequest = FeedRequest(
                                siteId = SiteId.GUAZIMANHUA,
                                section = "popular",
                                sort = FeedSort.POPULAR,
                            ),
                            isRanked = true,
                        ),
                    )
                }
            }
            HomeFeed(
                siteId = SiteId.GUAZIMANHUA,
                heroItems = popular?.items?.take(6) ?: page.items.take(6),
                sections = sections,
                primaryFeedPage = page,
            )
        },
    )

    override suspend fun loadFeed(request: FeedRequest): FeedPage {
        if (request.section.equals(GuazimanhuaSitePlugin.CHAPTERS_SECTION, ignoreCase = true)) {
            val comicId = request.category?.trim()?.takeIf { it.isNotEmpty() && it.all(Char::isDigit) }
                ?: request.query?.trim()?.takeIf { it.isNotEmpty() && it.all(Char::isDigit) }
                ?: throw SiteException.ParseError("章节请求缺少漫画编号", siteId = SiteId.GUAZIMANHUA)
            return api.buildChapterFeed(comicId)
        }
        val page = request.page.coerceAtLeast(1)
        val query = request.query?.trim().orEmpty()
        val url = routing.resolveFeedUrl(request, page, query)
        val html = api.fetchHtml(url)
        val doc = Jsoup.parse(html, url)
        val rank = request.section in guaziRanks
        // 先识别显式空状态再扫描正文卡片：空页侧栏的推荐卡片绝不能被当成结果。
        val emptyState = routing.looksLikeEmptyState(doc, html)
        val items = if (emptyState) emptyList() else parser.parseComicCards(doc, rank)
        if (items.isEmpty()) {
            // An explicit site empty-state is a genuine zero-result; anything else means the
            // markup no longer matches the parser and MUST surface as an error, not as "0 条".
            if (emptyState) {
                return FeedPage(
                    items = emptyList(),
                    nextPage = null,
                    hasMore = false,
                    title = query.ifEmpty { routing.sectionTitle(request.section) },
                )
            }
            throw SiteException.ParseError(
                "瓜子漫画列表结构不可识别（$url）",
                siteId = SiteId.GUAZIMANHUA,
            )
        }
        val hasMore = !rank && routing.hasNextPage(doc, url, page)
        return FeedPage(
            items = items,
            nextPage = if (hasMore) page + 1 else null,
            hasMore = hasMore,
            title = query.ifEmpty { routing.sectionTitle(request.section) },
        )
    }

    /**
     * `category.php` honours `sort` for both keyword and section requests, so every mapped
     * value in [GuazimanhuaSitePlugin.FEED_SORTS] genuinely changes the request. Chapter feeds are lists only.
     */
    override fun supportedSorts(request: FeedRequest): List<FeedSort> =
        if (request.section in guaziRanks || request.section.equals(GuazimanhuaSitePlugin.CHAPTERS_SECTION, ignoreCase = true)) {
            emptyList()
        } else {
            GuazimanhuaSitePlugin.FEED_SORTS
        }

    override suspend fun search(request: FeedRequest): FeedPage = loadFeed(request)

    override val supportedScopes: Set<SearchScope> = setOf(SearchScope.ALL)

    override fun supportedSearchSorts(scope: SearchScope): List<FeedSort> = GuazimanhuaSitePlugin.FEED_SORTS
}
