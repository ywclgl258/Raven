package com.raven.app.core.sitespi

import com.raven.app.core.common.RustParsers
import java.net.URLEncoder

/** Shared HTML cleanup and URL component codecs. */
object HtmlUrlCleaner {
    fun cleanText(raw: String): String {
        if (raw.none { it == '\u200b' || it == '\ufeff' || it == '\u0085' || it.isWhitespace() }) return raw
        return transform(0, raw)
    }

    fun decodeBasicHtmlEntities(raw: String): String =
        if ('&' in raw) transform(1, raw) else raw

    fun encodePathSegment(raw: String): String = transform(2, raw)

    fun encodeQueryParam(raw: String): String {
        // Standalone plugins use form encoding in the isolated DEX worker, which has no host JNI.
        if (!RustParsers.available) return URLEncoder.encode(raw, "UTF-8")
        return transform(3, raw)
    }

    fun decodeUrlComponent(raw: String): String =
        if ('%' in raw || '+' in raw) transform(4, raw) else raw

    fun decodePathSegment(raw: String): String =
        if ('%' in raw) transform(5, raw) else raw

    /** Query pairs retain wire order, duplicate names and empty values. */
    fun parseQueryPairs(rawQuery: String?): List<Pair<String, String>> {
        if (rawQuery.isNullOrEmpty()) return emptyList()
        return request(6, rawQuery) {
            buildList { while (hasRemaining()) add(text() to text()) }
        }.orEmpty()
    }

    /** Split before decoding %2F. Some legacy routes use form-style '+' for spaces in paths. */
    @JvmOverloads
    fun decodePathSegments(rawPath: String?, plusAsSpace: Boolean = false): List<String> {
        if (rawPath.isNullOrEmpty()) return emptyList()
        return request(if (plusAsSpace) 8 else 7, rawPath) {
            buildList { while (hasRemaining()) add(text()) }
        }.orEmpty()
    }

    fun deduplicateImageExtension(url: String): String = transform(9, url)

    fun stripFragment(url: String): String =
        if ('#' in url) transform(10, url) else url

    private fun transform(mode: Int, value: String): String =
        checkNotNull(request(mode, value) { text() }) { "HTML/URL operation 849/$mode unavailable" }

    private fun <T> request(mode: Int, value: String, read: RustParsers.Frame.() -> T): T? =
        RustParsers.largeRequest(849, {
            int(mode)
            text(value)
        }, read)
}
