package com.raven.app.core.sitespi

import com.raven.app.core.common.UrlSanitizer

/**
 * Shared listing-card field helpers: whitespace-safe title fallback, thumbnail candidate
 * selection, and absolute URL resolution. Selectors and model mapping stay site-specific.
 */
object VideoCardFields {

    /** Cleaned [primary] text, falling back to cleaned [fallback] (usually `img[alt]`) when blank. */
    fun title(primary: String?, fallback: String? = null): String =
        HtmlUrlCleaner.cleanText(primary.orEmpty())
            .ifBlank { HtmlUrlCleaner.cleanText(fallback.orEmpty()) }

    /**
     * First usable thumbnail candidate: skips blank values, `data:` URIs, and any [rejectPrefixes]
     * (e.g. `/template/` placeholder art).
     */
    fun thumbnail(
        candidates: List<String?>,
        rejectPrefixes: List<String> = emptyList(),
    ): String? = candidates.firstOrNull { raw ->
        !raw.isNullOrBlank() &&
            !raw.startsWith("data:", ignoreCase = true) &&
            rejectPrefixes.none { raw.startsWith(it, ignoreCase = true) }
    }

    /** Resolves [raw] against [baseUrl]; blank or unsafe values become an empty string. */
    fun absolute(baseUrl: String, raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        return UrlSanitizer.resolveRelative(baseUrl, raw).orEmpty()
    }
}
