package com.raven.app.sites.comic

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.sitespi.HtmlUrlCleaner
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

private val legacyChapterImage = Regex("""https://img\.guazicdn\.com/th/comics/chapters/[^\s"'<>\\]+""")

internal data class GuaziChapter(val comicId: String, val title: String, val pages: List<GalleryPage>)

internal fun parseGuaziChapter(
    html: String,
    chapterUrl: String,
    site: SiteDescriptor,
    preloadedDoc: Document? = null,
): GuaziChapter {
    fun build(comicId: String, title: String, images: List<String>) = GuaziChapter(
        comicId,
        HtmlUrlCleaner.cleanText(title),
        images.distinct().mapIndexed { offset, imageUrl ->
            val index = offset + 1
            GalleryPage(index = index, pageUrl = "$chapterUrl#$index", imageUrl = imageUrl)
        },
    )
    if (preloadedDoc == null) {
        RustParsers.parseText(365, html) {
            val comicId = text().also { require(it.all(Char::isDigit)) }
            val title = text()
            val images = buildList<String> {
                while (hasRemaining()) {
                    sequenceOf(text(), text(), text()).guaziImageCandidates()
                        .firstOrNull { isChapterImage(it, site) }?.let(::add)
                }
            }
            build(comicId, title, images)
        }?.takeIf { it.pages.isNotEmpty() }?.let { return it }
    }
    val doc = preloadedDoc ?: Jsoup.parse(html, chapterUrl)
    val comicId = doc.selectFirst("a[href*='comic.php?id=']")?.attr("href")
        ?.substringAfter("id=", "")?.substringBefore("&")
        ?.takeIf { it.isNotEmpty() && it.all(Char::isDigit) }.orEmpty()
    val stream = doc.selectFirst(".comic-page-stream")
    val images = if (stream != null) {
        stream.select("img.reading-image").chapterImageUrls(site)
    } else {
        legacyChapterImage.findAll(html).map { it.value.replace("&amp;", "&") }
            .filter { isChapterImage(it, site) }.toList()
            .ifEmpty { doc.select(".reader-images img, .chapter-images img").chapterImageUrls(site) }
    }
    return build(comicId, doc.title().substringBefore("漫画在线阅读"), images)
}

private fun Iterable<Element>.chapterImageUrls(site: SiteDescriptor): List<String> =
    mapNotNull { image -> image.guaziImageCandidates().firstOrNull { isChapterImage(it, site) } }

internal fun Element.guaziImageCandidates(): Sequence<String> =
    sequenceOf("data-src", "data-original", "src").map { attr(it) }.guaziImageCandidates()

internal fun Sequence<String>.guaziImageCandidates(): Sequence<String> =
    map { it.trim() }
        .filter { it.isNotEmpty() }
        .map { if (it.startsWith("//")) "https:$it" else it }

private fun isChapterImage(url: String, site: SiteDescriptor): Boolean =
    ComicUrl.parseStrictHttps(url)?.let { site.matchesMediaHost(it.host) } == true
