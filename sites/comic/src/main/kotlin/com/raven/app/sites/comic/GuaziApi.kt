package com.raven.app.sites.comic

import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.LruCache
import com.raven.app.core.sitespi.getHtmlPage
import kotlinx.coroutines.CancellationException
import org.jsoup.Jsoup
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
        val html = fetchHtml(canonicalChapterUrl)
        val doc = Jsoup.parse(html, canonicalChapterUrl)
        val comicId = doc.selectFirst("a[href*='comic.php?id=']")?.attr("href")
            ?.substringAfter("id=", "")?.substringBefore("&")
            ?.takeIf { it.isNotEmpty() && it.all(Char::isDigit) }
            .orEmpty()
        val title = HtmlUrlCleaner.cleanText(doc.title().substringBefore("漫画在线阅读"))
            .ifBlank { "章节 $chapterId" }
        val pages = loadChapterPages(chapterId, preloadedHtml = html, preloadedDoc = doc)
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
        val html = preloadedHtml ?: fetchHtml(url, allowCache = allowCache)
        val pages = parseGuaziChapterPages(html, url, descriptor, preloadedDoc)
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
        val html = fetchHtml(canonical, allowCache = !forSync)
        val doc = Jsoup.parse(html, canonical)
        val chapters = parser.parseChapterEntries(doc, strict = forSync)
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

    suspend fun fetchHtml(url: String, allowCache: Boolean = true): String {
        val response = try {
            httpClient.getHtmlPage(
                url = url,
                descriptor = descriptor,
                allowCache = allowCache,
            )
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
        response.throwIfNotSuccessful(SiteId.GUAZIMANHUA, descriptor.displayName)
        return response.bodyText()
    }
}
