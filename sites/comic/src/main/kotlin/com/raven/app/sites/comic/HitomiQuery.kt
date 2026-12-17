package com.raven.app.sites.comic

import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.SearchScope
import com.raven.app.core.sitespi.FeedTitles
import com.raven.app.sites.comic.HitomiProtocol.VALID_FACET_FIELDS

internal fun HitomiSitePlugin.buildQuery(request: FeedRequest, excludeTags: List<String>): String {
    val raw = request.query?.trim().orEmpty()
    val categoryValue = request.category?.trim()?.takeIf { it.isNotEmpty() }
        ?: request.section?.takeIf { it in HitomiSitePlugin.CATEGORIES }
        ?: request.advancedFilters.category?.trim()?.takeIf { it.isNotEmpty() }
    val parts = mutableListOf<String>()
    if (categoryValue != null) {
        parts.add("type:${categoryValue.lowercase().replace(' ', '_')}")
    }
    if (raw.isNotEmpty()) {
        val formatted = when (request.scope) {
            SearchScope.AUTHOR -> scopedHitomiQuery("artist", raw)
            SearchScope.CHARACTER -> scopedHitomiQuery("character", raw)
            SearchScope.TAG -> scopedHitomiQuery("tag", raw)
            SearchScope.ALL -> raw
        }
        parts.add(formatted)
    }
    request.advancedFilters.includeTags
        .mapNotNull { formatHitomiTerm(it, exclude = false) }
        .forEach(parts::add)

    excludeTags.mapNotNull { formatHitomiTerm(it, exclude = true) }.forEach(parts::add)
    return parts.distinct().joinToString(" ")
}

private fun scopedHitomiQuery(defaultPrefix: String, raw: String): String {
    val trimmed = raw.trim()
    val colonIdx = trimmed.indexOf(':')
    if (colonIdx > 0 && colonIdx < trimmed.lastIndex) {
        val field = trimmed.substring(0, colonIdx).trim().lowercase()
        val value = trimmed.substring(colonIdx + 1).trim()
        if (field in VALID_FACET_FIELDS) {
            val normalized = value.replace(SPACE_SEPARATOR_REGEX, "_").trim('_')
            if (normalized.isNotEmpty()) return "$field:$normalized"
        } else {
            return "$defaultPrefix:${trimmed.replace(SPACE_SEPARATOR_REGEX, "_")}"
        }
    }
    return "$defaultPrefix:${trimmed.replace(SPACE_SEPARATOR_REGEX, "_")}"
}

private val SPACE_SEPARATOR_REGEX = Regex("""\s+""")

internal fun HitomiSitePlugin.formatHitomiTerm(raw: String, exclude: Boolean): String? {
    val cleaned = raw.trim()
        .let { if (exclude) it.removePrefix("-").trim() else it }
        .replace("\"", "")
    if (cleaned.isEmpty() || cleaned.contains('/') || cleaned.contains('#')) return null
    val prefix = if (exclude) "-" else ""
    val colonIdx = cleaned.indexOf(':')
    if (colonIdx > 0 && colonIdx < cleaned.lastIndex) {
        val field = cleaned.substring(0, colonIdx).trim().lowercase()
        val value = cleaned.substring(colonIdx + 1).trim()
            .replace(HitomiSitePlugin.HITOMI_TERM_SEPARATOR_REGEX, "_")
            .trim('_')
        if (value.isEmpty()) return null
        return if (field in VALID_FACET_FIELDS) {
            "$prefix$field:$value"
        } else {
            "$prefix$value"
        }
    }
    val normalized = cleaned.replace(HitomiSitePlugin.HITOMI_TERM_SEPARATOR_REGEX, "_").trim('_')
    if (normalized.isEmpty()) return null
    return "$prefix$normalized"
}

internal fun HitomiSitePlugin.isPopularSection(request: FeedRequest): Boolean =
    request.section?.lowercase() in HitomiSitePlugin.POPULAR_SECTION_PERIODS

internal fun HitomiSitePlugin.isPopularRequest(request: FeedRequest): Boolean =
    isPopularSection(request) || request.sort == FeedSort.POPULAR

internal fun HitomiSitePlugin.resolvePopularPeriod(request: FeedRequest): String =
    HitomiSitePlugin.POPULAR_SECTION_PERIODS[request.section?.lowercase()] ?: "year"

internal fun HitomiSitePlugin.feedHeading(request: FeedRequest): String = when (request.section?.lowercase()) {
    "popular_today" -> "今日热门"
    "popular_week" -> "本周热门"
    "popular_month" -> "本月热门"
    "popular" -> "年度热门"
    else -> FeedTitles.categoryTitle(request.category, HitomiSitePlugin.CATEGORIES)
        ?: FeedTitles.knownSectionTitle(request.section, HitomiSitePlugin.CATEGORIES)
        ?: request.query?.takeIf { it.isNotBlank() }
        ?: "最新画廊"
}

internal fun HitomiSitePlugin.extractGalleryId(raw: String): String? {
    val parsed = ComicUrl.parse(raw)?.takeIf { descriptor.matchesHost(it.host) } ?: return null
    val match = HitomiSitePlugin.GALLERY_PATH_REGEX.matchEntire(parsed.encodedPath) ?: return null
    return match.groupValues.drop(1).firstOrNull { it.isNotBlank() }
}

internal fun HitomiSitePlugin.extractPageIdentity(raw: String): Pair<String, Int>? {
    val parsed = ComicUrl.parse(raw)?.takeIf { descriptor.matchesHost(it.host) } ?: return null
    val id = HitomiSitePlugin.READER_PATH_REGEX.matchEntire(parsed.encodedPath)?.groupValues?.get(1) ?: return null
    val page = parsed.fragment?.toIntOrNull()?.takeIf { it > 0 } ?: return null
    return id to page
}
