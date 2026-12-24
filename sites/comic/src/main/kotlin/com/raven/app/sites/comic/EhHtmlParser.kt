package com.raven.app.sites.comic

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.LinkResolver
import org.jsoup.Jsoup
import org.jsoup.nodes.Document

/**
 * Pure HTML parsers for E-Hentai and ExHentai listing, detail, comment, preview, and reader pages.
 * Extracted from [EhSharedEngine] so network/session logic and DOM extraction stay modular.
 */
internal class EhHtmlParser(
    internal val descriptor: SiteDescriptor,
    internal val siteId: SiteId,
    internal val requiresAuthGate: Boolean,
    internal val linkResolver: LinkResolver,
) {

    fun checkAccess(body: String, feed: Document? = null) {
        // Titles and tags inside a gallery grid can quote the site's own warning messages.
        fun hasWarning(message: String) = body.contains(message, ignoreCase = true) &&
            (feed == null || feed.getElementsContainingOwnText(message).any { it.closest(".itg") == null })
        if (hasWarning("Image View Limit Exceeded")) {
            throw SiteException.QuotaExceeded(
                message = "原站图片配额已用尽，请稍后重试",
                siteId = siteId,
            )
        }
        if (hasWarning("temporarily banned") || hasWarning("excessive pageloads")) {
            throw SiteException.RateLimited(
                message = "原站访问频率已受限，请稍后重试",
                siteId = siteId,
            )
        }
        if (hasWarning("This gallery has been removed") || hasWarning("pining for the fjords")) {
            throw SiteException.NotFound(
                message = "该画廊已被原站移除",
                siteId = siteId,
            )
        }
        if (requiresAuthGate) {
            val hasHtml = body.contains("<html", ignoreCase = true)
            val hasGalleryGrid = body.contains("class=\"itg", ignoreCase = true) ||
                body.contains("id=\"gn\"", ignoreCase = true) ||
                body.contains("id=\"img\"", ignoreCase = true)
            val isLoginPrompt = body.contains("act=Login", ignoreCase = true) && !hasGalleryGrid
            if ((!hasHtml && !hasGalleryGrid) || isLoginPrompt) {
                throw SiteException.AuthRequired(
                    message = if (isLoginPrompt) EX_SESSION_EXPIRED else EX_ACCESS_DENIED,
                    siteId = siteId,
                )
            }
        }
    }

    fun parseFeed(
        body: String,
        baseUrl: String,
        page: Int,
        clientLanguage: ComicLanguage,
        heading: String,
    ): FeedPage = ehParseFeed(body, baseUrl, page, clientLanguage, heading)

    fun parseGalleryDetail(body: String, canonicalUrl: String): GalleryDetail =
        ehParseGalleryDetail(body, canonicalUrl)

    fun parsePreviewLinks(doc: Document): List<GalleryPage> =
        parsePreviewLinks(doc.outerHtml(), doc.location())

    fun parsePreviewLinks(html: String, baseUrl: String): List<GalleryPage> =
        RustParsers.request(375, {
            text(baseUrl)
            strings(descriptor.allHosts.toList())
            text(html)
        }) {
            buildList {
                while (hasRemaining()) {
                    val index = int()
                    val href = text()
                    val dataSrc = text()
                    val src = text()
                    val thumb = ehNormalizeThumbUrl(dataSrc.ifBlank { src }, href)
                    add(GalleryPage(index = index, pageUrl = href, thumbUrl = thumb.takeIf { it.isNotEmpty() }))
                }
            }
        } ?: fallbackPreviewLinks(Jsoup.parse(html, baseUrl))

    private fun fallbackPreviewLinks(doc: Document): List<GalleryPage> {
        val pages = doc.select("#gdt a[href]").mapNotNull { anchor ->
            val href = anchor.absUrl("href")
            val index = ehExtractPageIndex(href, descriptor) ?: return@mapNotNull null
            val thumb = anchor.selectFirst("img")?.let { img ->
                ehNormalizeThumbUrl(img.attr("data-src").ifBlank { img.attr("src") }, href)
            }
            GalleryPage(
                index = index,
                pageUrl = href,
                thumbUrl = thumb?.takeIf { it.isNotEmpty() },
            )
        }
        return pages.distinctBy { it.index }.sortedBy { it.index }
    }

    fun parsePageImage(
        body: String,
        pageUrl: String,
        expectedIndex: Int,
        preferOriginal: Boolean,
    ): GalleryPage {
        checkAccess(body)
        data class RawPageImage(
            val imgSrc: String,
            val reloadToken: String,
            val originalHref: String,
            val originalSize: String,
        )

        val raw = RustParsers.request(307, { text(body) }) {
            RawPageImage(text(), text(), text(), text())
        } ?: run {
            val doc = Jsoup.parse(body, pageUrl)
            RawPageImage(
                imgSrc = doc.selectFirst("img#img")?.attr("src").orEmpty(),
                reloadToken = NL_TOKEN_REGEX.find(body)?.groupValues?.get(1).orEmpty(),
                originalHref = doc.selectFirst("a[href*=fullimg.php]")?.attr("href").orEmpty(),
                originalSize = ORIGINAL_SIZE_REGEX.find(doc.body().text())
                    ?.groupValues?.get(1)?.let { HtmlUrlCleaner.cleanText(it) }.orEmpty(),
            )
        }
        val displayUrl = ehResolveHttps(raw.imgSrc, pageUrl)
        if (displayUrl.contains("509.gif", ignoreCase = true) ||
            displayUrl.contains("509s.gif", ignoreCase = true)
        ) {
            throw SiteException.QuotaExceeded("原站图片配额已用尽，请稍后重试", siteId = siteId)
        }
        if (displayUrl.isBlank()) {
            throw SiteException.ParseError("原站未返回 HTTPS 图片地址，请重试此页", siteId = siteId)
        }

        val reloadToken = raw.reloadToken.ifBlank { null }
        val originalUrl = ehResolveHttps(raw.originalHref, pageUrl).takeIf { ComicUrl.parseStrictHttps(it) != null }
        val originalSize = raw.originalSize.ifBlank { null }

        val chosenImageUrl = if (preferOriginal && !originalUrl.isNullOrBlank()) originalUrl else displayUrl

        return GalleryPage(
            index = expectedIndex,
            pageUrl = pageUrl,
            imageUrl = chosenImageUrl,
            originalImageUrl = originalUrl,
            reloadToken = reloadToken,
            originalSizeLabel = originalSize,
        )
    }

    private companion object {
        private val NL_TOKEN_REGEX = Regex("""nl\(['"]([A-Za-z0-9-]+)['"]\)""")
        private val ORIGINAL_SIZE_REGEX = Regex(
            """(?:Load|Download)\s+original[^,]*,\s*size:\s*([\d.]+\s*[KMGT]?B)""",
            RegexOption.IGNORE_CASE,
        )
    }
}
