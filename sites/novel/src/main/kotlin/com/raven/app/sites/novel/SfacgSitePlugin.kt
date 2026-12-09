package com.raven.app.sites.novel

import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSection
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.HomeFeed
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.NovelChapterContent
import com.raven.app.core.model.NovelDetail
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.NovelSource
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.SitePlugin
import java.net.URI

/**
 * SF轻小说 (SiteId.SFACG) plugin: server-rendered lists, ranked charts, its own search endpoint
 * (no captcha, no login) and free chapters read straight from the chapter page.
 */
class SfacgSitePlugin(
    private val http: HttpClientAdapter,
) : SitePlugin {

    override val descriptor: SiteDescriptor = SfacgDescriptor.descriptor

    override val feedSource: FeedSource = object : FeedSource {
        override suspend fun loadHome(language: ComicLanguage): HomeFeed {
            val latest = fetchList(page = 1)
            val ranked = fetchRanking()
            val hero = latest.take(5).ifEmpty { ranked.take(5) }
            val sections = buildList {
                if (latest.isNotEmpty()) {
                    add(
                        FeedSection(
                            id = "latest",
                            title = "最新作品",
                            items = latest,
                            seeAllRequest = FeedRequest(SiteId.SFACG, section = "latest", sort = FeedSort.NEWEST),
                        ),
                    )
                }
                if (ranked.isNotEmpty()) {
                    add(
                        FeedSection(
                            id = "rank",
                            title = "月票榜",
                            items = ranked,
                            isRanked = true,
                            seeAllRequest = FeedRequest(SiteId.SFACG, section = "rank", sort = FeedSort.POPULAR),
                        ),
                    )
                }
            }
            return HomeFeed(siteId = SiteId.SFACG, heroItems = hero, sections = sections)
        }

        override suspend fun loadFeed(request: FeedRequest): FeedPage {
            val page = request.page.coerceAtLeast(1)
            return if (request.sort == FeedSort.POPULAR || request.section == "rank") {
                FeedPage(items = fetchRanking(), hasMore = false, title = "月票榜")
            } else {
                val items = fetchList(page)
                FeedPage(
                    items = items,
                    nextPage = if (items.size >= PAGE_SIZE) page + 1 else null,
                    hasMore = items.size >= PAGE_SIZE,
                    title = "最新作品",
                )
            }
        }

        override fun supportedSorts(request: FeedRequest): List<FeedSort> =
            listOf(FeedSort.NEWEST, FeedSort.POPULAR)
    }

    override val searchSource: SearchSource = object : SearchSource {
        override val supportedScopes: Set<SearchScope> = setOf(SearchScope.ALL)

        override fun supportedSearchSorts(scope: SearchScope): List<FeedSort> = listOf(FeedSort.RELEVANCE)

        override suspend fun search(request: FeedRequest): FeedPage {
            val query = request.query?.trim().orEmpty()
            if (query.isEmpty()) throw SiteException.ParseError("SF轻小说搜索关键词不能为空", siteId = SiteId.SFACG)
            val url = SfacgDescriptor.SEARCH_URL + "/?Key=" +
                HtmlUrlCleaner.encodeQueryParam(query) + "&S=1&SS=0"
            val items = SfacgParsers.parseBookList(getPageText(url))
            return FeedPage(items = items, hasMore = false, totalCount = items.size, title = query)
        }
    }

    override val novelSource: NovelSource = object : NovelSource {
        override suspend fun loadNovelDetail(url: String): NovelDetail {
            val novelId = extractNovelId(url)
                ?: throw SiteException.ParseError("无法解析 SF轻小说 作品地址：" + url, siteId = SiteId.SFACG)
            val detailHtml = getPageText(SfacgDescriptor.novelUrl(novelId))
            val catalogHtml = getPageText(SfacgDescriptor.catalogUrl(novelId))
            return SfacgParsers.parseNovelDetail(novelId, detailHtml, catalogHtml)
        }

        override suspend fun loadChapterContent(chapterUrl: String): NovelChapterContent {
            val path = runCatching { URI(chapterUrl.trim()).rawPath }.getOrNull()
            val (novelId, chapterId) = SfacgParsers.parseNovelPath(path)
                ?: throw SiteException.ParseError("无法解析 SF轻小说 章节地址：" + chapterUrl, siteId = SiteId.SFACG)
            if (chapterId == null) {
                throw SiteException.ParseError("地址不是章节：" + chapterUrl, siteId = SiteId.SFACG)
            }
            val (title, blocks) = SfacgParsers.parseChapterPage(getPageText(SfacgDescriptor.BASE_URL + path))
            if (blocks.isEmpty()) {
                throw SiteException.Forbidden(message = "该章节需要原站购买或登录后阅读", siteId = SiteId.SFACG)
            }
            return NovelChapterContent(
                siteId = SiteId.SFACG,
                novelId = novelId,
                chapterId = chapterId,
                title = title.ifEmpty { "正文" },
                url = SfacgDescriptor.BASE_URL + path,
                blocks = blocks,
            )
        }
    }

    override val linkResolver: LinkResolver = object : LinkResolver {
        override fun canHandle(url: String): Boolean {
            val uri = runCatching { URI(url.trim()) }.getOrNull() ?: return false
            val host = uri.host?.lowercase() ?: return false
            val scheme = uri.scheme?.lowercase() ?: return false
            return descriptor.matchesHost(host) && (scheme == "https" || scheme == "http")
        }

        override fun canonicalize(url: String): String? {
            val uri = runCatching { URI(url.trim()) }.getOrNull() ?: return null
            val host = uri.host?.lowercase() ?: return null
            if (!descriptor.matchesHost(host)) return null
            val path = uri.rawPath ?: return null
            val parsed = SfacgParsers.parseNovelPath(path) ?: return null
            return when {
                parsed.second == null -> SfacgDescriptor.novelUrl(parsed.first)
                else -> SfacgDescriptor.BASE_URL + path
            }
        }

        override fun resolve(url: String): ResolvedLink? {
            val canonical = canonicalize(url) ?: return null
            val path = runCatching { URI(canonical).rawPath }.getOrNull() ?: return null
            val (novelId, chapterId) = SfacgParsers.parseNovelPath(path) ?: return null
            return ResolvedLink.Novel(
                siteId = SiteId.SFACG,
                id = novelId,
                canonicalUrl = SfacgDescriptor.novelUrl(novelId),
                chapterId = chapterId,
                chapterUrl = if (chapterId != null) canonical else null,
            )
        }
    }

    private suspend fun fetchList(page: Int): List<MediaItem> {
        val url = if (page <= 1) {
            SfacgDescriptor.BASE_URL + "/List/"
        } else {
            SfacgDescriptor.BASE_URL + SfacgDescriptor.LIST_PAGE_PATH + "?PageIndex=" + page
        }
        return SfacgParsers.parseBookList(getPageText(url))
    }

    private suspend fun fetchRanking(): List<MediaItem> =
        SfacgParsers.parseRanking(getPageText(SfacgDescriptor.BASE_URL + SfacgDescriptor.RANK_PATH))

    private fun extractNovelId(url: String): String? =
        linkResolver.canonicalize(url)
            ?.let { runCatching { URI(it).rawPath }.getOrNull() }
            ?.let(SfacgParsers::parseNovelPath)
            ?.first

    private suspend fun getPageText(url: String): String =
        http.getText(
            url = url,
            siteId = SiteId.SFACG,
            headers = mapOf(
                "User-Agent" to SfacgDescriptor.descriptor.networkProfile.userAgent,
                "Referer" to SfacgDescriptor.BASE_URL + "/",
                "Accept-Language" to "zh-CN,zh;q=0.9",
            ),
        ).bodyText()

    private companion object {
        const val PAGE_SIZE = 20
    }
}
