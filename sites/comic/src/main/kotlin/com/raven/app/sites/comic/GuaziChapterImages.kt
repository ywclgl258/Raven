package com.raven.app.sites.comic

import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.SitePageParser
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

internal data class GuaziChapter(val comicId: String, val title: String, val pages: List<GalleryPage>)

internal fun parseGuaziChapter(
    html: String,
    chapterUrl: String,
    site: SiteDescriptor,
    // GuaziApi forwards this argument for compatibility. The raw HTML includes legacy script URLs.
    @Suppress("UNUSED_PARAMETER") preloadedDoc: Document? = null,
    frame: ByteArray? = null,
): GuaziChapter {
    val chapter = SitePageParser(365).decode(html, frame) {
        val comicId = text().also { require(it.all(Char::isDigit)) }
        val title = HtmlUrlCleaner.cleanText(text())
        val images = buildList<String> {
            while (hasRemaining()) {
                sequenceOf(text(), text(), text()).guaziImageCandidates()
                    .firstOrNull { isChapterImage(it, site) }?.let(::add)
            }
        }
        val pages = images.distinct().mapIndexed { offset, imageUrl ->
            val index = offset + 1
            GalleryPage(index = index, pageUrl = "$chapterUrl#$index", imageUrl = imageUrl)
        }
        GuaziChapter(comicId, title, pages)
    }
    if (chapter == null) throw SiteException.ParseError("瓜子漫画章节结构不可识别", siteId = site.id)
    return chapter
}

internal fun Element.guaziImageCandidates(): Sequence<String> =
    sequenceOf("data-src", "data-original", "src").map { attr(it) }.guaziImageCandidates()

internal fun Sequence<String>.guaziImageCandidates(): Sequence<String> =
    map { it.trim() }
        .filter { it.isNotEmpty() }
        .map { if (it.startsWith("//")) "https:$it" else it }

private fun isChapterImage(url: String, site: SiteDescriptor): Boolean =
    ComicUrl.parseStrictHttps(url)?.let { site.matchesMediaHost(it.host) } == true
