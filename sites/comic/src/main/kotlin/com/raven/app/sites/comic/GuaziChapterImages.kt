package com.raven.app.sites.comic

import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.SiteDescriptor
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

private val legacyChapterImage = Regex("""https://img\.guazicdn\.com/th/comics/chapters/[^\s"'<>\\]+""")

internal fun parseGuaziChapterPages(
    html: String,
    chapterUrl: String,
    site: SiteDescriptor,
    preloadedDoc: Document? = null,
): List<GalleryPage> {
    val doc = preloadedDoc ?: Jsoup.parse(html, chapterUrl)
    val stream = doc.selectFirst(".comic-page-stream")
    val images = if (stream != null) {
        stream.select("img.reading-image").chapterImageUrls(site)
    } else {
        legacyChapterImage.findAll(html).map { it.value.replace("&amp;", "&") }
            .filter { isChapterImage(it, site) }.toList()
            .ifEmpty { doc.select(".reader-images img, .chapter-images img").chapterImageUrls(site) }
    }
    return images.distinct().mapIndexed { offset, imageUrl ->
        val index = offset + 1
        GalleryPage(index = index, pageUrl = "$chapterUrl#$index", imageUrl = imageUrl)
    }
}

private fun Iterable<Element>.chapterImageUrls(site: SiteDescriptor): List<String> =
    mapNotNull { image -> image.guaziImageCandidates().firstOrNull { isChapterImage(it, site) } }

internal fun Element.guaziImageCandidates(): Sequence<String> =
    sequenceOf("data-src", "data-original", "src")
        .map { attr(it).trim() }
        .filter { it.isNotEmpty() }
        .map { if (it.startsWith("//")) "https:$it" else it }

private fun isChapterImage(url: String, site: SiteDescriptor): Boolean =
    ComicUrl.parseStrictHttps(url)?.let { site.matchesMediaHost(it.host) } == true
