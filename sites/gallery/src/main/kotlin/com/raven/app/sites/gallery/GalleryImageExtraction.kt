package com.raven.app.sites.gallery

import com.raven.app.core.common.UrlSanitizer
import org.jsoup.nodes.Element

/**
 * Lazy-load image URL extraction, ad/icon filtering, and `srcset` selection for gallery plugins.
 * URL parsing primitives live in [GalleryUrlUtils].
 */
internal object GalleryImageExtraction {
    private val imageExtensionRegex = Regex(
        "\\.(?:jpe?g|png|webp|gif|avif|bmp)(?:$|[?#])",
        RegexOption.IGNORE_CASE,
    )
    private val vectorExtensionRegex = Regex(
        "\\.(?:svg|ico)(?:$|[?#])",
        RegexOption.IGNORE_CASE,
    )
    internal val nonContentHosts = setOf(
        "gravatar.com",
        "s.w.org",
        "doubleclick.net",
        "googlesyndication.com",
        "googleadservices.com",
        "facebook.com",
        "connect.facebook.net",
        "analytics.google.com",
    )
    private val adOrIconPathRegex = Regex(
        "(?:^|/)(?:wp-includes|themes|plugins|emoji|smilies|favicon|ads|advert|banner|banners)/|" +
            "(?:^|[/_.-])(?:site-logo|favicon|spacer|blank|pixel|1x1|doubleclick|adsense)(?:[/_.-]|\\.[a-z0-9]+$)|" +
            "(?:^|/)(?:logo|avatar|banner|icon)(?:[_-](?:author|site|ad|ads|small|thumb|header|footer|\\d+))*\\.[a-z0-9]+$",
        RegexOption.IGNORE_CASE,
    )
    internal val chromeAltLabels = setOf(
        "logo",
        "site logo",
        "avatar",
        "banner",
        "ad",
        "ads",
        "advertisement",
        "icon",
    )
    private val lazyImageAttributes = listOf(
        "data-orig-file",
        "data-large-file",
        "data-full-url",
        "data-original",
        "data-lazy-src",
        "data-src",
        "data-url",
    )
    private val srcsetAttributes = listOf(
        "data-lazy-srcset",
        "data-srcset",
        "srcset",
    )

    private const val MIN_MEANINGFUL_DIMENSION_PX = 48

    /**
     * Extracts the best image URL from an `<img>` element, handling lazy-load attributes
     * (`data-orig-file`, `data-original`, `data-lazy-src`, `data-src`), `srcset`, and `src`.
     * Never follows parent `<a href>` — suitable for card thumbnails and image-element inspection.
     */
    fun extractImgElementUrl(img: Element, baseUrl: String): String? {
        for (attr in lazyImageAttributes) {
            val raw = img.attr(attr).trim()
            if (raw.isNotEmpty()) {
                val resolved = GalleryUrlUtils.resolveAbsoluteUrl(raw, baseUrl)
                if (resolved != null && !isLikelyAdOrIconUrl(resolved)) return resolved
            }
        }
        for (attr in srcsetAttributes) {
            val raw = img.attr(attr).trim()
            if (raw.isNotEmpty()) {
                val resolved = GalleryUrlUtils.pickBestSrcsetUrl(raw, baseUrl)
                if (resolved != null && !isLikelyAdOrIconUrl(resolved)) return resolved
            }
        }
        val srcRaw = img.absUrl("src").ifBlank { img.attr("src") }
        val resolvedSrc = GalleryUrlUtils.resolveAbsoluteUrl(srcRaw, baseUrl)
        return resolvedSrc?.takeUnless { isLikelyAdOrIconUrl(it) }
    }

    /**
     * Extracts candidate high-resolution image URLs from an `<a>` or `<img>` element in priority order:
     * 1. High-resolution `<a href>` (when [preferAnchorHref] is true and href points to an image/CDN)
     * 2. Lazy-load image attributes (`data-orig-file`, `data-original`, `data-lazy-src`, `data-src`)
     * 3. Highest-resolution `srcset` candidate
     * 4. Standard `img[src]`
     */
    fun extractGalleryImageCandidates(
        element: Element,
        baseUrl: String,
        preferAnchorHref: Boolean = true,
        allowedUrlSubstrings: Set<String> = emptySet(),
    ): List<String> {
        val candidates = ArrayList<String>(4)
        val anchor = when {
            element.tagName().equals("a", ignoreCase = true) -> element
            else -> element.closest("a")
        }
        val img = when {
            element.tagName().equals("img", ignoreCase = true) -> element
            else -> element.selectFirst("img")
        }

        val imgFilteredOut = img != null && (
            img.attr("alt").trim().lowercase() in chromeAltLabels || isTinyIconElement(img)
        )
        if (!imgFilteredOut && preferAnchorHref && anchor != null) {
            val hrefRaw = anchor.absUrl("href").ifBlank { anchor.attr("href") }
            val resolvedHref = GalleryUrlUtils.resolveAbsoluteUrl(hrefRaw, baseUrl)
            if (resolvedHref != null && isLikelyImageHref(resolvedHref, allowedUrlSubstrings)) {
                candidates += resolvedHref
            }
        }

        if (img != null && !imgFilteredOut) {
            for (attr in lazyImageAttributes) {
                val raw = img.attr(attr).trim()
                if (raw.isNotEmpty()) {
                    GalleryUrlUtils.resolveAbsoluteUrl(raw, baseUrl)?.let { candidates += it }
                }
            }
            for (attr in srcsetAttributes) {
                val raw = img.attr(attr).trim()
                if (raw.isNotEmpty()) {
                    GalleryUrlUtils.pickBestSrcsetUrl(raw, baseUrl)?.let { candidates += it }
                }
            }
            val srcRaw = img.absUrl("src").ifBlank { img.attr("src") }
            GalleryUrlUtils.resolveAbsoluteUrl(srcRaw, baseUrl)?.let { candidates += it }
        }

        return candidates.distinct()
    }

    fun isLikelyImageHref(url: String, allowedUrlSubstrings: Set<String> = emptySet()): Boolean {
        if (!GalleryUrlUtils.isSafeHttps(url)) return false
        if (isLikelyAdOrIconUrl(url)) return false
        val path = GalleryUrlUtils.parseUri(url)?.rawPath.orEmpty()
        if (imageExtensionRegex.containsMatchIn(path)) return true
        if (allowedUrlSubstrings.isNotEmpty() && allowedUrlSubstrings.any { url.contains(it, ignoreCase = true) }) {
            // Avoid matching HTML post links on the main site unless they live under an image upload path
            if (path.endsWith(".html", ignoreCase = true) || path.endsWith("/")) return false
            return true
        }
        return false
    }

    fun isLikelyAdOrIconUrl(url: String): Boolean {
        val uri = GalleryUrlUtils.parseUri(url) ?: return true
        val host = uri.host?.lowercase() ?: return true
        if (nonContentHosts.any { UrlSanitizer.hostMatchesDomain(host, it) }) return true
        val path = uri.rawPath.orEmpty()
        if (vectorExtensionRegex.containsMatchIn(path)) return true
        if (adOrIconPathRegex.containsMatchIn(path)) return true
        return false
    }

    fun isTinyIconElement(img: Element): Boolean {
        val w = img.attr("width").trim().toIntOrNull() ?: return false
        val h = img.attr("height").trim().toIntOrNull() ?: return false
        return w in 1..MIN_MEANINGFUL_DIMENSION_PX && h in 1..MIN_MEANINGFUL_DIMENSION_PX
    }

    fun extractAspectRatio(img: Element?): Float? {
        if (img == null) return null
        val w = img.attr("width").trim().toIntOrNull() ?: return null
        val h = img.attr("height").trim().toIntOrNull() ?: return null
        return if (w > 0 && h > 0) w.toFloat() / h.toFloat() else null
    }
}
