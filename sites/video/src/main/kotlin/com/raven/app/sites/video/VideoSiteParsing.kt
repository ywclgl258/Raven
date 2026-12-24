package com.raven.app.sites.video

import com.raven.app.core.common.MediaDateParser
import com.raven.app.core.common.RustParsers
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.VideoCardFields
import java.net.URI

internal object VideoSiteParsing {
    fun recognizesPage(operation: Int, html: String): Boolean? =
        RustParsers.parseText(operation, html) { int().also { require(it in 0..1) } == 1 }

    private val isoDatePrefixRegex = Regex("^(\\d{4}-\\d{2}-\\d{2})(?:[T\\s].*)?$")
    private val embeddedIsoDateRegex = Regex("(\\d{4}-\\d{2}-\\d{2})")

    fun resolveAbsolute(baseUrl: String, raw: String?): String = VideoCardFields.absolute(baseUrl, raw)

    fun parseQueryParams(uri: URI): Map<String, List<String>> =
        HtmlUrlCleaner.parseQueryPairs(uri.rawQuery)
            .filter { it.first.isNotEmpty() }
            .groupBy({ it.first }, { it.second })

    fun queryParam(uri: URI, name: String): String? =
        HtmlUrlCleaner.parseQueryPairs(uri.rawQuery)
            .firstOrNull { it.first == name }
            ?.second

    fun pathSegments(uri: URI): List<String> =
        HtmlUrlCleaner.decodePathSegments(uri.rawPath, plusAsSpace = false)

    fun parseDurationSeconds(raw: String?): Int? {
        val text = HtmlUrlCleaner.cleanText(raw.orEmpty())
        if (text.isEmpty()) return null
        return checkNotNull(RustParsers.parseText(100, text) { int() }) { "Rust op 100 unavailable" }
            .takeIf { it > 0 }
    }

    fun parseCount(raw: String?): Long? {
        val text = HtmlUrlCleaner.cleanText(raw.orEmpty())
        if (text.isEmpty()) return null
        return checkNotNull(RustParsers.parseText(101, text) { long() }) { "Rust op 101 unavailable" }
            .takeIf { it >= 0 }
    }

    /**
     * Normalizes a site rating string (e.g. `92%`, `4.6 / 5`, `4.5★`) to a 0..5 star float.
     */
    fun parseRatingStars(raw: String?): Float? {
        val text = HtmlUrlCleaner.cleanText(raw.orEmpty())
        if (text.isEmpty()) return null
        return checkNotNull(RustParsers.parseText(102, text) { Float.fromBits(int()) }) { "Rust op 102 unavailable" }
            .takeIf { it in 0f..5f }
    }

    /**
     * Vertical height parsed strictly from explicit filename tokens (`4K`, `2K`, `1080p`,
     * `1920x1080`). Rejects bare numeric video IDs or query parameters so files like
     * `9001.mp4?expires=1760` never collide with a bogus height.
     */
    fun parseStreamHeightFromFilename(rawFilename: String): Int {
        val clean = rawFilename.substringBefore('?').substringBefore('#').trim()
        if (clean.isEmpty()) return 0
        return checkNotNull(RustParsers.parseText(103, clean) { int() }) { "Rust op 103 unavailable" }
    }

    /**
     * Vertical height for sorting/labels. Accepts `1080p`, `1080`, `1920x1080`, and the `2K`/`4K`
     * aliases Hanime1 uses, so alias labels sort and match like their numeric height.
     */
    fun parseStreamHeight(label: String): Int {
        val text = label.trim()
        if (text.isEmpty()) return 0
        return checkNotNull(RustParsers.parseText(104, text) { int() }) { "Rust op 104 unavailable" }
    }

    /**
     * Normalizes a raw date string (ISO-8601 timestamp, `YYYY-MM-DD`, or relative date like `3 days ago`)
     * into a clean display/filter label when recognized by [MediaDateParser].
     */
    fun extractDateLabel(raw: String?): String? {
        val clean = HtmlUrlCleaner.cleanText(raw.orEmpty())
        if (clean.isEmpty()) return null
        isoDatePrefixRegex.matchEntire(clean)?.let { return it.groupValues[1] }
        embeddedIsoDateRegex.find(clean)?.let { return it.groupValues[1] }
        return if (MediaDateParser.parseMediaDateLabelToEpochDay(clean) != null) clean else null
    }
}
