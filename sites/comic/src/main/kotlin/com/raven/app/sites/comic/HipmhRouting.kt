package com.raven.app.sites.comic

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.FeedTitles
import com.raven.app.core.sitespi.HtmlUrlCleaner

internal fun hipmhRoute(
    section: String?,
    page: Int,
    query: String,
    sort: FeedSort? = null,
    archiveId: Int = 0,
    search: Boolean = false,
): String? = RustParsers.request(390, {
    val id = section?.trim()?.lowercase().orEmpty()
    int(page)
    int(if (search) HipmhSitePlugin.SEARCH_PAGE_SIZE else HipmhSitePlugin.PAGE_SIZE)
    text(id)
    text(query)
    text(sort?.name.orEmpty())
    int(HipmhSitePlugin.GENRE_IDS[id] ?: 0)
    int(archiveId)
    flag(search)
}) { feedRoute(ComicUrl.requireParse(HipmhSitePlugin.API_BASE, SiteId.HIPMH)) }

/**
 * Builds `/v1/mangas` URLs. `sort` overrides the section's default only where the site actually
 * accepts it: the keyword and status/category entries ignore `sort`, so it is only emitted for
 * the generic list entry (no section filters). `supportedSorts` mirrors this exactly.
 */
internal fun buildListUrl(section: String?, page: Int, query: String, sort: FeedSort? = null): String {
    hipmhRoute(section, page, query, sort)?.let { return it }
    val params = mutableListOf<String>()
    if (query.isNotEmpty()) {
        params += "keyword=${encode(query)}"
    } else {
        when (val id = section?.trim()?.lowercase().orEmpty()) {
            "popular", "weekly" -> params += "sort=popular"
            "new" -> params += "sort=latest"
            "ongoing" -> {
                params += "status=ongoing"
                params += "sort=updated"
            }
            "completed" -> {
                params += "status=completed"
                params += "sort=updated"
            }
            "cat_cn" -> params += "category=2"
            "cat_ko" -> params += "category=1"
            else -> {
                val genre = HipmhSitePlugin.GENRE_IDS[id]
                if (genre != null) {
                    params += "genre=$genre"
                } else {
                    // Only the unfiltered list entry lets the caller's sort reach the request.
                    params += "sort=${sortParam(sort)}"
                }
            }
        }
    }
    params += "page=$page"
    params += "per_page=${HipmhSitePlugin.PAGE_SIZE}"
    return "${HipmhSitePlugin.API_BASE}/v1/mangas?" + params.joinToString("&")
}

private fun sortParam(sort: FeedSort?): String = when (sort) {
    FeedSort.POPULAR -> "popular"
    else -> "updated"
}

/**
 * Declared sorts per section. Sections whose URL is sort-fixed (popular / weekly / new /
 * status / category / genre) advertise only the value their URL actually encodes, so the UI
 * can never offer a selection that fails to change the request.
 */
internal fun sortsForSection(section: String?): List<FeedSort> = when (section?.trim()?.lowercase().orEmpty()) {
    "", "latest" -> HipmhSitePlugin.SORT_OVERRIDABLE_SORTS
    "popular", "weekly" -> listOf(FeedSort.POPULAR)
    else -> listOf(FeedSort.NEWEST)
}

internal fun sectionTitle(section: String?): String {
    val channel = if (section.equals("weekly", ignoreCase = true)) "popular" else section
    return FeedTitles.sectionTitle(HipmhSitePlugin.SECTIONS, channel, "最近更新", ignoreCase = true)
}

internal fun encode(raw: String): String = HtmlUrlCleaner.encodeQueryParam(raw)

internal fun parseChapterHid(url: String): String? {
    val parsed = ComicUrl.parse(url) ?: return null
    val segments = parsed.pathSegments
    val idx = segments.indexOf("chapter")
    if (idx < 0) return null
    val candidate = segments.getOrNull(idx + 1) ?: return null
    return if (candidate == "go") {
        parsed.queryParameter("hid")?.takeIf { it.isNotBlank() }
    } else {
        candidate.takeIf { it.isNotBlank() }
    }
}

internal fun extractWorkSlug(url: String): String? {
    val parsed = ComicUrl.parse(url) ?: return null
    val segments = parsed.pathSegments
    val idx = segments.indexOf("works")
    if (idx >= 0 && idx + 1 < segments.size) {
        return segments[idx + 1].takeIf { it.isNotBlank() }
    }
    return null
}

internal fun isAltLine(url: String): Boolean =
    ComicUrl.parse(url)?.queryParameter("altLine") == "1"
