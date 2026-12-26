package com.raven.app.sites.novel

import com.raven.app.core.common.RustParsers
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSection
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.HomeFeed
import com.raven.app.core.model.NovelChapterContent
import com.raven.app.core.model.NovelContentBlock
import com.raven.app.core.model.NovelDetail
import com.raven.app.core.model.ReaderMenuLayout
import com.raven.app.core.model.ReaderSection
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.model.WorkLayout
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.NovelSource
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.WorkFeatures
import com.raven.app.core.sitespi.isChallengeResponse
import com.raven.app.core.sitespi.suspendRunCatching
import com.raven.app.core.sitespi.SitePageParser
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteParsedResponse
import com.raven.app.core.sitespi.throwIfNotSuccessful
import java.net.URI
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.withTimeoutOrNull

class LinovelibSitePlugin(
    private val http: HttpClientAdapter,
) : SitePlugin {

    override val descriptor: SiteDescriptor = LinovelibDescriptor.descriptor

    override suspend fun workFeatures() = WorkFeatures(
        layout = WorkLayout(menu = ReaderMenuLayout(
            toolbar = listOf(ReaderSection.CATALOG, ReaderSection.TYPOGRAPHY, ReaderSection.EXPORT, ReaderSection.SETTINGS),
        )),
    )

    override val feedSource: FeedSource = object : FeedSource {
        override suspend fun loadHome(language: ComicLanguage): HomeFeed = homeUpdates(language).last()

        override fun homeUpdates(
            language: ComicLanguage,
            mediaKind: com.raven.app.core.model.MediaKind?,
        ): kotlinx.coroutines.flow.Flow<HomeFeed> {
            val updates = FeedRequest(id, section = "lastupdate", sort = FeedSort.NEWEST)
            return com.raven.app.core.sitespi.progressiveHomeFeed(
                concurrent = true,
                loadPrimary = { loadFeed(updates) },
                loadSecondary = {
                    coroutineScope {
                        listOf("monthvisit", "weekvisit", "full").map { async { shelf(it) } }.awaitAll().filterNotNull()
                    }.takeIf { it.isNotEmpty() }
                },
                assemble = { latest, shelves ->
                    val resolvedShelves = shelves.orEmpty()
                    HomeFeed(
                        siteId = id, heroItems = (resolvedShelves.firstOrNull()?.items ?: latest.items).take(5),
                        sections = resolvedShelves, primaryFeedPage = latest, primaryFeedRequest = updates,
                    )
                },
            )
        }

        private suspend fun shelf(sectionId: String): FeedSection? {
            val section = descriptor.sections.first { it.id == sectionId }
            val request = FeedRequest(id, section = sectionId, sort = section.defaultSort)
            val page = suspendRunCatching { withTimeoutOrNull(3_000) { loadFeed(request) } }
                .onFailure {
                    if (it is SiteException.Cancelled) throw it
                    RavenLog.w("Linovelib", "$sectionId unavailable (${it.javaClass.simpleName})")
                }.getOrNull()
            if (page == null || page.items.isEmpty()) return null
            return FeedSection(
                id = section.id, title = section.title, subtitle = section.subtitle,
                items = page.items.take(10), seeAllRequest = request, isRanked = sectionId != "full",
            )
        }

        override suspend fun loadFeed(request: FeedRequest): FeedPage {
            val ranking = normalizeRanking(request)
            val (section, page, path) = nativeTopRequest(ranking) ?: topRequest(ranking)
            val source = getPage("${LinovelibDescriptor.BASE_URL}$path", LinovelibParsers.rankingParser(page), RANK_MARKERS)
            val (items, next) = LinovelibParsers.parseTopPage(source.response.bodyText(), page, source.parsedFrame)
            val hasMore = next ?: (items.size >= PAGE_THRESHOLD)
            return FeedPage(
                title = section.title,
                items = items,
                nextPage = if (hasMore) page + 1 else null,
                hasMore = hasMore,
            )
        }

        override fun supportedSorts(request: FeedRequest): List<FeedSort> {
            val selected = descriptor.sections.firstOrNull { it.id == request.section }
            return selected?.fixedSort()?.let { listOf(it) } ?: descriptor.feedSorts
        }
    }

    override val novelSource: NovelSource = object : NovelSource {
        override suspend fun loadNovelDetail(url: String): NovelDetail = coroutineScope {
            val novelId = extractNovelId(url)
                ?: throw SiteException.ParseError("无法解析轻小说 ID：$url", siteId = SiteId.LINOVELIB)
            val base = "${LinovelibDescriptor.BASE_URL}/novel/$novelId"
            val detailDeferred = async { getPage("$base.html", SitePageParser(320), DETAIL_MARKERS) }
            val catalogDeferred = async {
                val number = novelId.toLongOrNull()?.takeIf { it >= 0 && it.toString() == novelId }
                getPage("$base/catalog", number?.let { SitePageParser(4) }, CATALOG_MARKERS, number ?: 0)
            }
            val detail = detailDeferred.await()
            val catalog = catalogDeferred.await()
            LinovelibParsers.parseNovelDetail(
                novelId, detail.response.bodyText(), catalog.response.bodyText(), detail.parsedFrame, catalog.parsedFrame,
            )
        }

        override suspend fun loadChapterContent(chapterUrl: String): NovelChapterContent {
            val normalized = linkResolver.canonicalize(chapterUrl)
                ?: throw SiteException.ParseError("无效章节地址：$chapterUrl", siteId = SiteId.LINOVELIB)
            val path = URI(normalized).rawPath
            val parsedPath = LinovelibParsers.parseNovelPath(path)
                ?: throw SiteException.ParseError("无法解析章节 ID：$chapterUrl", siteId = SiteId.LINOVELIB)
            val novelId = parsedPath.first
            val chapterId = parsedPath.second
                ?: throw SiteException.ParseError("无法解析章节 ID：$chapterUrl", siteId = SiteId.LINOVELIB)

            val allBlocks = mutableListOf<NovelContentBlock>()
            var currentPath: String? = path
            var chapterTitle = ""
            var prevUrl: String? = null
            var nextUrl: String? = null
            val visited = LinkedHashSet<String>()

            while (currentPath != null && visited.size < MAX_SUBPAGES && visited.add(currentPath)) {
                val first = visited.size == 1
                val source = getPage(
                    "${LinovelibDescriptor.BASE_URL}$currentPath", LinovelibParsers.chapterParser(novelId, chapterId, first),
                    CHAPTER_MARKERS,
                )
                val parsed = LinovelibParsers.chapterStep(
                    source.response.bodyText(), novelId, chapterId, first, source.parsedFrame,
                )
                if (chapterTitle.isEmpty()) chapterTitle = parsed.title
                parsed.prevHref?.let { prevUrl = "${LinovelibDescriptor.BASE_URL}$it" }
                allBlocks += parsed.blocks
                nextUrl = parsed.nextHref?.let { "${LinovelibDescriptor.BASE_URL}$it" }
                currentPath = parsed.continuation
            }
            if (currentPath != null || allBlocks.isEmpty()) {
                throw SiteException.ParseError("轻小说章节内容不完整", siteId = SiteId.LINOVELIB)
            }

            return NovelChapterContent(
                siteId = SiteId.LINOVELIB,
                novelId = novelId,
                chapterId = chapterId,
                title = chapterTitle.ifEmpty { "正文" },
                url = normalized,
                blocks = allBlocks,
                prevChapterUrl = prevUrl,
                nextChapterUrl = nextUrl,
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
            val scheme = uri.scheme?.lowercase() ?: return null
            if (scheme != "https" && scheme != "http") return null
            val path = uri.rawPath ?: return null
            LinovelibParsers.parseNovelPath(path) ?: return null
            return "${LinovelibDescriptor.BASE_URL}$path"
        }

        override fun resolve(url: String): ResolvedLink? {
            val canonical = canonicalize(url) ?: return null
            val path = URI(canonical).rawPath
            val (novelId, chapterId) = LinovelibParsers.parseNovelPath(path) ?: return null
            return ResolvedLink.Novel(
                siteId = SiteId.LINOVELIB,
                id = novelId,
                canonicalUrl = "${LinovelibDescriptor.BASE_URL}/novel/$novelId.html",
                chapterId = chapterId,
                chapterUrl = if (chapterId != null) canonical else null,
            )
        }
    }

    internal data class TopRequest(val section: SiteSectionSpec, val page: Int, val path: String)

    private fun SiteSectionSpec.fixedSort(): FeedSort? =
        defaultSort.takeIf { it == FeedSort.DEFAULT || id.startsWith("wenku_") }

    // The upstream allvisit URL now serves monthvisit. Keep saved requests on that ranking.
    private fun normalizeRanking(request: FeedRequest): FeedRequest {
        val selected = descriptor.sections.firstOrNull { it.id == request.section }
        selected?.fixedSort()?.let { return request.copy(sort = it) }
        return when {
            request.sort == FeedSort.VIEWS || (request.section == "allvisit" && request.sort == FeedSort.DEFAULT) ->
                request.copy(section = "monthvisit", sort = FeedSort.VIEWS_MONTH)
            selected == null && request.sort == FeedSort.DEFAULT -> request.copy(section = "lastupdate")
            else -> request
        }
    }

    internal fun nativeTopRequest(request: FeedRequest): TopRequest? = RustParsers.request(325, {
        text(request.section.orEmpty())
        text(request.sort.name)
        int(request.page)
        int(descriptor.sections.size)
        descriptor.sections.forEach {
            text(it.id)
            text(it.defaultSort.name)
        }
    }) {
        val section = descriptor.sections[int().also { require(it in descriptor.sections.indices) }]
        val page = int().also { require(it > 0) }
        val path = text().also {
            require(it.startsWith("/top/") || it.startsWith("/topfull/") || it.startsWith(IMPRINT_PATH))
        }
        TopRequest(section, page, path)
    }

    private fun topRequest(request: FeedRequest): TopRequest {
        val section = resolveSection(request)
        val page = request.page.coerceAtLeast(1)
        if (section.id.startsWith("wenku_")) {
            val sortId = section.id.removePrefix("wenku_")
            return TopRequest(section, page, "$IMPRINT_PATH$sortId&page=$page")
        }
        val path = if (section.id == "full") "topfull/allvisit" else "top/${section.id}"
        return TopRequest(section, page, "/$path/$page.html")
    }

    private fun resolveSection(request: FeedRequest): SiteSectionSpec {
        val sections = descriptor.sections
        val selected = sections.firstOrNull { it.id == request.section }
        if (selected != null) {
            if (request.sort == FeedSort.DEFAULT || request.sort == selected.defaultSort) return selected
            if (request.sort == FeedSort.NEWEST && selected.id in NEWEST_COMPATIBLE_SECTIONS) return selected
        }
        return sections.firstOrNull { it.defaultSort == request.sort } ?: sections.first()
    }

    private fun extractNovelId(url: String): String? {
        val canonical = linkResolver.canonicalize(url) ?: return null
        return LinovelibParsers.parseNovelPath(URI(canonical).rawPath)?.first
    }

    private suspend fun getPage(
        url: String,
        parser: SitePageParser?,
        contentMarkers: List<String>,
        argument: Long = 0L,
    ): SiteParsedResponse {
        val request = SiteHttpRequest(
            url = url,
            siteId = SiteId.LINOVELIB,
            headers = mapOf(
                "User-Agent" to LinovelibDescriptor.descriptor.networkProfile.userAgent,
                "Referer" to "${LinovelibDescriptor.BASE_URL}/",
                "Accept-Language" to "zh-CN,zh;q=0.9",
            ),
        )
        val result = parser?.fetch(http, request, argument) ?: SiteParsedResponse(http.execute(request), null)
        val response = result.response
        val html = response.bodyText()
        val challenge = response.isChallengeResponse(html, validContentMarkers = contentMarkers)
        response.throwIfNotSuccessful(
            siteId = SiteId.LINOVELIB,
            displayName = "哔哩轻小说",
            bodyText = html,
            challengeDetector = { _, _ -> challenge },
            customError = { code, resp, _ ->
                when (code) {
                    403 -> SiteException.Forbidden(
                        isChallenge = challenge,
                        message = "哔哩轻小说拒绝访问 (HTTP 403)",
                        siteId = SiteId.LINOVELIB,
                    )
                    404 -> SiteException.NotFound("轻小说页面不存在 (HTTP 404)", siteId = SiteId.LINOVELIB)
                    429 -> SiteException.RateLimited(
                        retryAfterSeconds = resp.retryAfterSeconds,
                        message = "哔哩轻小说请求过于频繁 (HTTP 429)",
                        siteId = SiteId.LINOVELIB,
                    )
                    503 -> SiteException.Network("哔哩轻小说服务暂不可用 (HTTP 503)", siteId = SiteId.LINOVELIB)
                    else -> SiteException.Network("哔哩轻小说请求失败 (HTTP $code)", siteId = SiteId.LINOVELIB)
                }
            },
        )
        if (challenge) {
            throw SiteException.Forbidden(
                isChallenge = true,
                message = "哔哩轻小说触发人机验证，请稍后重试",
                siteId = SiteId.LINOVELIB,
            )
        }
        return result
    }

    private companion object {
        const val PAGE_THRESHOLD = 20
        const val MAX_SUBPAGES = 20
        const val IMPRINT_PATH = "/modules/article/toplist.php?order=lastupdate&sortid="
        val RANK_MARKERS = listOf("rank_d_b_name")
        val DETAIL_MARKERS = listOf("og:novel:book_name", "book-name")
        val CATALOG_MARKERS = listOf("chapter-list")
        val CHAPTER_MARKERS = listOf("id=\"TextContent\"", "id='TextContent'")
        val NEWEST_COMPATIBLE_SECTIONS = setOf("lastupdate", "postdate", "full")
    }
}
