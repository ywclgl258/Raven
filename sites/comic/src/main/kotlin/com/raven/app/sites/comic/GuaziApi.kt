package com.raven.app.sites.comic

import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.LruCache
import com.raven.app.core.sitespi.SitePageParser
import com.raven.app.core.sitespi.SiteParsedResponse
import com.raven.app.core.sitespi.htmlPageRequest
import kotlinx.coroutines.CancellationException
import org.jsoup.nodes.Document

/**
 * Network and chapter operations for the 瓜子漫画 plugin (guazimanhua).
 */
internal class GuaziApi(
    private val httpClient: HttpClientAdapter,
    private val descriptor: SiteDescriptor,
    private val parser: GuaziParser,
) {
    private val chapterPagesCache = LruCache<String, List<GalleryPage>>(maxEntries = 64, ttlMs = 15 * 60_000L)

    suspend fun loadChapterDetail(url: String): GalleryDetail {
        val parsed = ComicUrl.parseStrictHttps(url)?.takeIf { descriptor.matchesHost(it.host) }
            ?: throw SiteException.ParseError("无法识别瓜子漫画章节地址：$url", siteId = SiteId.GUAZIMANHUA)
        val chapterId = parsed.queryParameter("id")?.takeIf { it.isNotEmpty() && it.all(Char::isDigit) }
            ?: throw SiteException.ParseError("无法识别瓜子漫画章节地址：$url", siteId = SiteId.GUAZIMANHUA)
        val canonicalChapterUrl = "${descriptor.baseUrl}/chapter.php?id=$chapterId"
        val page = fetchHtml(canonicalChapterUrl, SitePageParser(365))
        val chapter = parseGuaziChapter(page.response.bodyText(), canonicalChapterUrl, descriptor, frame = page.parsedFrame)
        val comicId = chapter.comicId
        val title = chapter.title.ifBlank { "章节 $chapterId" }
        val pages = cacheChapterPages(chapterId, chapter.pages, allowEmpty = false)
        return GalleryDetail(
            item = MediaItem(
                siteId = SiteId.GUAZIMANHUA,
                id = if (comicId.isNotBlank()) "$comicId:$chapterId" else chapterId,
                url = canonicalChapterUrl,
                kind = MediaKind.SERIAL_COMIC,
                title = title,
                pageCount = pages.size,
                extra = buildMap {
                    put("chapterId", chapterId)
                    if (comicId.isNotBlank()) put("comicId", comicId)
                },
            ),
            pageCount = pages.size,
            pages = pages,
            chaptersUrl = comicId.takeIf { it.isNotBlank() }
                ?.let { "${descriptor.baseUrl}/comic.php?id=$it#chapters" },
        )
    }

    suspend fun loadChapterPages(
        chapterId: String,
        preloadedHtml: String? = null,
        preloadedDoc: Document? = null,
        allowCache: Boolean = true,
        allowEmpty: Boolean = false,
    ): List<GalleryPage> {
        val url = "${descriptor.baseUrl}/chapter.php?id=$chapterId"
        if (allowCache && preloadedHtml == null && preloadedDoc == null) {
            chapterPagesCache.get(chapterId)?.let { return it }
        }
        val page = if (preloadedHtml == null) fetchHtml(url, SitePageParser(365), allowCache) else null
        val html = preloadedHtml ?: requireNotNull(page).response.bodyText()
        val pages = parseGuaziChapter(html, url, descriptor, preloadedDoc, page?.parsedFrame).pages
        return cacheChapterPages(chapterId, pages, allowEmpty)
    }

    private fun cacheChapterPages(chapterId: String, pages: List<GalleryPage>, allowEmpty: Boolean): List<GalleryPage> {
        if (pages.isEmpty() && !allowEmpty) {
            throw SiteException.ParseError("瓜子漫画章节未找到可浏览的图片", SiteId.GUAZIMANHUA)
        }
        if (pages.isNotEmpty()) {
            chapterPagesCache.put(chapterId, pages)
        }
        return pages
    }

    suspend fun buildChapterFeed(comicId: String, forSync: Boolean = false): FeedPage {
        val canonical = "${descriptor.baseUrl}/comic.php?id=$comicId"
        val page = fetchHtml(canonical, SitePageParser(364), allowCache = !forSync)
        val chapters = parser.parseChapterEntries(page.response.bodyText(), canonical, strict = forSync, frame = page.parsedFrame)
        val items = chapters.map { chapter ->
            MediaItem(
                siteId = SiteId.GUAZIMANHUA,
                id = "$comicId:${chapter.id}",
                url = "${descriptor.baseUrl}/chapter.php?id=${chapter.id}",
                kind = MediaKind.SERIAL_COMIC,
                title = chapter.title,
                extra = buildMap {
                    put("comicId", comicId)
                    put("chapterId", chapter.id)
                    if (chapter.locked) markRestrictedChapter()
                },
            )
        }
        return FeedPage(items = items, hasMore = false, title = "全部章节")
    }

    suspend fun fetchHtml(url: String, operation: SitePageParser, allowCache: Boolean = true): SiteParsedResponse {
        val result = try {
            operation.fetch(httpClient, htmlPageRequest(url, descriptor, allowCache = allowCache))
        } catch (e: CancellationException) {
            throw e
        } catch (e: SiteException) {
            throw e
        } catch (e: Exception) {
            throw SiteException.Network(
                message = "瓜子漫画网络请求失败：${e.message ?: "未知错误"}",
                siteId = SiteId.GUAZIMANHUA,
                cause = e,
            )
        }
        result.response.throwIfNotSuccessful(SiteId.GUAZIMANHUA, descriptor.displayName)
        return result
    }
}
