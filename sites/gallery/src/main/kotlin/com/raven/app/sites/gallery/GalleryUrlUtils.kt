package com.raven.app.sites.gallery

import com.raven.app.core.common.RustParsers
import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.sitespi.HtmlUrlCleaner
import org.jsoup.nodes.Element
import org.jsoup.parser.Parser
import java.net.URI

/**
 * Pure-JVM URL, lazy-load image, ad/icon filtering, and challenge-detection helpers
 * shared across all photo/gallery plugins without depending on OkHttp or `:core:network`.
 *
 * Image extraction and challenge detection live in [GalleryImageExtraction] and
 * [GalleryChallengeDetector]; this object keeps the historical call surface intact.
 */
internal object GalleryUrlUtils {
    private val srcsetWidthRegex = Regex("(\\d+)w$", RegexOption.IGNORE_CASE)
    private val srcsetDensityRegex = Regex("(\\d+(?:\\.\\d+)?)x$", RegexOption.IGNORE_CASE)

    fun parseUri(raw: String): URI? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.length > UrlSanitizer.MAX_URL_LENGTH) return null
        val direct = UrlSanitizer.parseUriOrNull(trimmed)
        if (direct != null) return direct
        val sanitized = trimmed.replace(" ", "%20")
        return UrlSanitizer.parseUriOrNull(sanitized)
    }

    fun isSafeHttps(raw: String): Boolean {
        val uri = parseUri(raw) ?: return false
        return uri.scheme.equals("https", ignoreCase = true) &&
            !uri.host.isNullOrBlank() &&
            uri.rawUserInfo.isNullOrEmpty()
    }

    fun isSafeHttpOrHttps(raw: String): Boolean {
        val uri = parseUri(raw) ?: return false
        val scheme = uri.scheme?.lowercase() ?: return false
        return (scheme == "https" || scheme == "http") &&
            !uri.host.isNullOrBlank() &&
            uri.rawUserInfo.isNullOrEmpty()
    }

    fun queryParameters(uri: URI): Map<String, String> = buildMap {
        for ((key, value) in HtmlUrlCleaner.parseQueryPairs(uri.rawQuery)) {
            if (key.isNotEmpty() && key !in this) put(key, value)
        }
    }

    fun queryParameter(uri: URI, name: String): String? =
        HtmlUrlCleaner.parseQueryPairs(uri.rawQuery)
            .firstOrNull { it.first == name }
            ?.second

    fun pathSegments(uri: URI): List<String> =
        HtmlUrlCleaner.decodePathSegments(uri.rawPath, plusAsSpace = true)

    fun resolveAbsoluteUrl(raw: String, baseUrl: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        val lower = trimmed.lowercase()
        if (lower.startsWith("data:") || lower.startsWith("javascript:") || lower.startsWith("blob:") || lower.startsWith("#")) {
            return null
        }
        val normalized = if (' ' in trimmed) trimmed.replace(" ", "%20") else trimmed
        if (lower.startsWith("//")) {
            return "https:$normalized".takeIf { isSafeHttps(it) }
        }
        if (lower.startsWith("http://") || lower.startsWith("https://")) {
            return normalized.takeIf { isSafeHttpOrHttps(it) }
        }
        return runCatching { URI(baseUrl).resolve(normalized).toString() }
            .getOrNull()
            ?.takeIf { isSafeHttpOrHttps(it) }
    }

    fun cleanHtmlText(raw: String): String {
        if (raw.isBlank()) return ""
        val unescaped = Parser.unescapeEntities(raw, false)
        return HtmlUrlCleaner.cleanText(unescaped)
    }

    /**
     * Picks the highest-resolution candidate URL from an HTML `srcset` attribute.
     * Supports both width descriptors (`1200w`) and pixel density descriptors (`2x`).
     */
    fun pickBestSrcsetUrl(srcset: String, baseUrl: String): String? {
        RustParsers.parseText(207, srcset) {
            buildList { while (hasRemaining()) add(text()) }
        }?.let { ranked ->
            return ranked.firstNotNullOfOrNull { resolveAbsoluteUrl(it, baseUrl) }
        }
        var bestUrl: String? = null
        var bestScore = -1.0
        for ((url, descriptor) in GallerySrcset.candidates(srcset)) {
            val resolved = resolveAbsoluteUrl(url, baseUrl) ?: continue
            val width = srcsetWidthRegex.matchEntire(descriptor)?.groupValues?.get(1)?.toDoubleOrNull()
            val density = srcsetDensityRegex.matchEntire(descriptor)?.groupValues?.get(1)?.toDoubleOrNull()
            val score = width ?: density?.times(1000.0) ?: 1.0
            if (score > bestScore) {
                bestScore = score
                bestUrl = resolved
            }
        }
        return bestUrl
    }

    fun extractImgElementUrl(img: Element, baseUrl: String): String? =
        GalleryImageExtraction.extractImgElementUrl(img, baseUrl)

    fun extractGalleryImageCandidates(
        element: Element,
        baseUrl: String,
        preferAnchorHref: Boolean = true,
        allowedUrlSubstrings: Set<String> = emptySet(),
    ): List<String> = GalleryImageExtraction.extractGalleryImageCandidates(
        element,
        baseUrl,
        preferAnchorHref,
        allowedUrlSubstrings,
    )

    fun isLikelyImageHref(url: String, allowedUrlSubstrings: Set<String> = emptySet()): Boolean =
        GalleryImageExtraction.isLikelyImageHref(url, allowedUrlSubstrings)

    fun isLikelyAdOrIconUrl(url: String): Boolean = GalleryImageExtraction.isLikelyAdOrIconUrl(url)

    fun isTinyIconElement(img: Element): Boolean = GalleryImageExtraction.isTinyIconElement(img)

    fun extractAspectRatio(img: Element?): Float? = GalleryImageExtraction.extractAspectRatio(img)

    fun isChallengeHtml(body: String, cfMitigatedHeader: String? = null): Boolean =
        GalleryChallengeDetector.isChallengeHtml(body, cfMitigatedHeader)
}

/**
 * A single decoded archive slug, never a path supplied by a search term or a shared link.
 *
 * Dots stay legal inside a title (`Vol.1`, `Dr. Stone`); only standalone `.`/`..` path segments
 * and the URL-hostile characters are rejected.
 */
internal fun gallerySlug(value: String): String? = value.trim()
    .takeIf { slug ->
        slug.length in 1..160 && slug != "." && slug != ".." &&
            slug.none { ch -> ch.isISOControl() || ch in "/\\?#%" }
    }
    ?.let(HtmlUrlCleaner::encodePathSegment)

/** Lowercases and hyphenates a search term into the site's archive slug shape. */
internal fun archiveSlug(term: String): String? {
    val slug = term.lowercase()
        .split(SLUG_SEPARATORS)
        .map { it.trim('.', '-') }
        .filter(String::isNotBlank)
        .joinToString("-")
        .replace(SLUG_DASH_RUN, "-")
    return gallerySlug(slug)
}

private val SLUG_SEPARATORS = Regex("[\\s/\\\\?#%]+")
private val SLUG_DASH_RUN = Regex("-{2,}")
