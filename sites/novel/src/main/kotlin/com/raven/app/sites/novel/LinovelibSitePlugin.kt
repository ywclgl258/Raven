package com.raven.app.sites.novel

import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSection
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.HomeFeed
import com.raven.app.core.model.NovelChapterContent
import com.raven.app.core.model.NovelContentBlock
import com.raven.app.core.model.NovelDetail
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.NovelSource
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SitePlugin
import java.net.URI

class LinovelibSitePlugin(
    private val http: HttpClientAdapter,
) : SitePlugin {

    override val descriptor: SiteDescriptor = LinovelibDescriptor.descriptor

    override val feedSource: FeedSource = object : FeedSource {
        override suspend fun loadHome(language: ComicLanguage): HomeFeed {
            val latest = fetchTopSection("lastupdate", page = 1)
            val popular = fetchTopSection("allvisit", page = 1)
            val hero = popular.take(5).ifEmpty { latest.take(5) }
            val sections = buildList {
                if (latest.isNotEmpty()) add(FeedSection(id = "lastupdate", title = "最近更新", items = latest))
                if (popular.isNotEmpty()) add(FeedSection(id = "allvisit", title = "总点击榜", items = popular))
            }
            return HomeFeed(siteId = SiteId.LINOVELIB, heroItems = hero, sections = sections)
        }

        override suspend fun loadFeed(request: FeedRequest): FeedPage {
            val sectionId = resolveSectionId(request)
            val page = request.page.coerceAtLeast(1)
            val items = fetchTopSection(sectionId, page)
            val hasMore = items.size >= PAGE_THRESHOLD
            return FeedPage(
                items = items,
                nextPage = if (hasMore) page + 1 else null,
                hasMore = hasMore,
            )
        }

        override fun supportedSorts(request: FeedRequest): List<FeedSort> =
            listOf(FeedSort.NEWEST, FeedSort.VIEWS, FeedSort.VIEWS_MONTH, FeedSort.LIKES, FeedSort.POPULAR)
    }

    override val novelSource: NovelSource = object : NovelSource {
        override suspend fun loadNovelDetail(url: String): NovelDetail {
            val novelId = extractNovelId(url)
                ?: throw SiteException.ParseError("无法解析轻小说 ID：$url", siteId = SiteId.LINOVELIB)
            val detailHtml = getPageText("${LinovelibDescriptor.BASE_URL}/novel/$novelId.html")
            val catalogHtml = getPageText("${LinovelibDescriptor.BASE_URL}/novel/$novelId/catalog")
            return LinovelibParsers.parseNovelDetail(novelId, detailHtml, catalogHtml)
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
                val html = getPageText("${LinovelibDescriptor.BASE_URL}$currentPath")
                val parsed = LinovelibParsers.parseChapterPage(html)
                if (chapterTitle.isEmpty()) chapterTitle = parsed.title
                if (visited.size == 1 && parsed.prevHref != null && !LinovelibParsers.isSameChapterSubpage(novelId, chapterId, parsed.prevHref)) {
                    prevUrl = "${LinovelibDescriptor.BASE_URL}${parsed.prevHref}"
                }
                allBlocks += parsed.blocks
                val candidateNext = parsed.nextHref
                if (LinovelibParsers.isSameChapterSubpage(novelId, chapterId, candidateNext)) {
                    currentPath = candidateNext
                } else {
                    nextUrl = candidateNext?.takeIf {
                        LinovelibParsers.parseNovelPath(it)?.second != null
                    }?.let { "${LinovelibDescriptor.BASE_URL}$it" }
                    currentPath = null
                }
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
            return descriptor.matchesHost(host) && uri.scheme?.equals("https", ignoreCase = true) != false
        }

        override fun canonicalize(url: String): String? {
            val uri = runCatching { URI(url.trim()) }.getOrNull() ?: return null
            val host = uri.host?.lowercase() ?: return null
            if (!descriptor.matchesHost(host)) return null
            val scheme = uri.scheme?.lowercase() ?: "https"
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

    private suspend fun fetchTopSection(sectionId: String, page: Int): List<com.raven.app.core.model.MediaItem> {
        val url = when (sectionId) {
            "full" -> "${LinovelibDescriptor.BASE_URL}/topfull/allvisit/$page.html"
            "allvisit", "monthvisit", "goodnum", "postdate", "lastupdate" ->
                "${LinovelibDescriptor.BASE_URL}/top/$sectionId/$page.html"
            else -> "${LinovelibDescriptor.BASE_URL}/top/lastupdate/$page.html"
        }
        return LinovelibParsers.parseTopList(getPageText(url))
    }

    private fun resolveSectionId(request: FeedRequest): String {
        request.section?.takeIf { it.isNotBlank() }?.let { return it }
        return when (request.sort) {
            FeedSort.VIEWS -> "allvisit"
            FeedSort.VIEWS_MONTH -> "monthvisit"
            FeedSort.LIKES -> "goodnum"
            FeedSort.POPULAR -> "full"
            else -> "lastupdate"
        }
    }

    private fun extractNovelId(url: String): String? {
        val canonical = linkResolver.canonicalize(url) ?: return null
        return LinovelibParsers.parseNovelPath(URI(canonical).rawPath)?.first
    }

    private suspend fun getPageText(url: String): String =
        http.getText(
            url = url,
            siteId = SiteId.LINOVELIB,
            headers = mapOf(
                "User-Agent" to LinovelibDescriptor.descriptor.networkProfile.userAgent,
                "Referer" to "${LinovelibDescriptor.BASE_URL}/",
                "Accept-Language" to "zh-CN,zh;q=0.9",
            ),
        ).bodyText()

    private companion object {
        const val PAGE_THRESHOLD = 20
        const val MAX_SUBPAGES = 20
    }
}
