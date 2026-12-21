package com.raven.app.sites.video

import com.raven.app.core.common.MediaDateParser
import com.raven.app.core.common.RustParsers
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.VideoCardFields
import java.net.URI
import kotlin.math.roundToLong

internal object VideoSiteParsing {
    fun recognizesPage(operation: Int, html: String): Boolean? =
        RustParsers.parseText(operation, html) { int().also { require(it in 0..1) } == 1 }

    private val colonDurationRegex = Regex("^(\\d+):(\\d{2})(?::(\\d{2}))?$")
    private val chineseDurationRegex = Regex("^(?:(\\d+)\\s*(?:小時|小时|時|时))?(?:(\\d+)\\s*分)?(?:(\\d+)\\s*秒)?$")
    private val isoDurationRegex = Regex("^PT(?:(\\d+)H)?(?:(\\d+)M)?(?:(\\d+)S)?$", RegexOption.IGNORE_CASE)
    private val countNumberRegex = Regex("([\\d,]+(?:\\.\\d+)?)\\s*([kKmMbB萬万千])?")
    private val ratingRegex = Regex("(?:评分\\s*)?(?:Average:\\s*)?(\\d+(?:\\.\\d+)?)\\s*(%|/\\s*5|★|星)?", RegexOption.IGNORE_CASE)
    private val heightRegex = Regex("(\\d{3,4})p?", RegexOption.IGNORE_CASE)

    private val fourKRegex = Regex("\\b(4k|uhd)\\b", RegexOption.IGNORE_CASE)
    private val twoKRegex = Regex("\\b(2k|qhd)\\b", RegexOption.IGNORE_CASE)
    private val resolutionPairRegex = Regex("(\\d{3,4})\\s*[x×]\\s*(\\d{3,4})", RegexOption.IGNORE_CASE)
    /** `1080p` style tokens win over unrelated 4-digit ids such as `9100-1080p.mp4`. */
    private val explicitHeightRegex = Regex("(\\d{3,4})\\s*p", RegexOption.IGNORE_CASE)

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
        RustParsers.parseText(100, text) { int() }?.let { seconds -> return seconds.takeIf { it > 0 } }

        colonDurationRegex.matchEntire(text)?.let { match ->
            val a = match.groupValues[1].toIntOrNull() ?: return null
            val b = match.groupValues[2].toIntOrNull() ?: return null
            val c = match.groupValues[3].takeIf { it.isNotEmpty() }?.toIntOrNull()
            val total = if (c != null) a * 3600 + b * 60 + c else a * 60 + b
            return total.takeIf { it > 0 }
        }

        isoDurationRegex.matchEntire(text)?.let { match ->
            val h = match.groupValues[1].toIntOrNull() ?: 0
            val m = match.groupValues[2].toIntOrNull() ?: 0
            val s = match.groupValues[3].toIntOrNull() ?: 0
            val total = h * 3600 + m * 60 + s
            return total.takeIf { it > 0 }
        }

        if (text.contains("分") || text.contains("秒") || text.contains("時") || text.contains("时")) {
            val match = chineseDurationRegex.find(text)
            if (match != null && match.value.isNotEmpty()) {
                val h = match.groupValues[1].toIntOrNull() ?: 0
                val m = match.groupValues[2].toIntOrNull() ?: 0
                val s = match.groupValues[3].toIntOrNull() ?: 0
                val total = h * 3600 + m * 60 + s
                if (total > 0) return total
            }
        }

        text.toIntOrNull()?.takeIf { it > 0 }?.let { return it }
        return null
    }

    fun parseCount(raw: String?): Long? {
        val text = HtmlUrlCleaner.cleanText(raw.orEmpty())
        if (text.isEmpty()) return null
        RustParsers.parseText(101, text) { long() }?.let { views -> return views.takeIf { it >= 0 } }
        val match = countNumberRegex.find(text) ?: return null
        val base = match.groupValues[1].replace(",", "").toDoubleOrNull() ?: return null
        val suffix = match.groupValues[2]
        val multiplier = when (suffix.lowercase()) {
            "k", "千" -> 1_000.0
            "萬", "万" -> 10_000.0
            "m" -> 1_000_000.0
            "b" -> 1_000_000_000.0
            else -> 1.0
        }
        return (base * multiplier).roundToLong().takeIf { it >= 0L }
    }

    /**
     * Normalizes a site rating string (e.g. `92%`, `4.6 / 5`, `4.5★`) to a 0..5 star float.
     */
    fun parseRatingStars(raw: String?): Float? {
        val text = HtmlUrlCleaner.cleanText(raw.orEmpty())
        if (text.isEmpty()) return null
        RustParsers.parseText(102, text) { Float.fromBits(int()) }?.let { stars ->
            return stars.takeIf { it in 0f..5f }
        }
        val match = ratingRegex.matchEntire(text) ?: return null
        val value = match.groupValues[1].toFloatOrNull() ?: return null
        val unit = match.groupValues[2]
        val stars = if (unit == "%") value / 20f else value
        return stars.takeIf { it in 0f..5f }
    }

    /**
     * Vertical height parsed strictly from explicit filename tokens (`4K`, `2K`, `1080p`,
     * `1920x1080`). Rejects bare numeric video IDs or query parameters so files like
     * `9001.mp4?expires=1760` never collide with a bogus height.
     */
    fun parseStreamHeightFromFilename(rawFilename: String): Int {
        val clean = rawFilename.substringBefore('?').substringBefore('#').trim()
        if (clean.isEmpty()) return 0
        RustParsers.parseText(103, clean) { int() }?.let { return it }
        if (fourKRegex.containsMatchIn(clean)) return 2160
        if (twoKRegex.containsMatchIn(clean)) return 1440
        explicitHeightRegex.find(clean)?.groupValues?.get(1)?.toIntOrNull()
            ?.takeIf { it in 144..4320 }?.let { return it }
        resolutionPairRegex.find(clean)?.groupValues?.let { groups ->
            val width = groups.getOrNull(1)?.toIntOrNull() ?: 0
            val height = groups.getOrNull(2)?.toIntOrNull() ?: 0
            if (height in 144..4320) return height
            if (width in 144..4320) return width
        }
        return 0
    }

    /**
     * Vertical height for sorting/labels. Accepts `1080p`, `1080`, `1920x1080`, and the `2K`/`4K`
     * aliases Hanime1 uses, so alias labels sort and match like their numeric height.
     */
    fun parseStreamHeight(label: String): Int {
        val text = label.trim()
        if (text.isEmpty()) return 0
        if ('?' !in text && '#' !in text) RustParsers.parseText(104, text) { int() }?.let { return it }
        parseStreamHeightFromFilename(text).takeIf { it > 0 }?.let { return it }
        return heightRegex.find(text)?.groupValues?.get(1)?.toIntOrNull()
            ?.takeIf { it in 144..4320 } ?: 0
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
