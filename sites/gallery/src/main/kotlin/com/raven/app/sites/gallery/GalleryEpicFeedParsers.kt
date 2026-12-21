package com.raven.app.sites.gallery

import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/** GalleryEpic feed card parsing and pagination helpers. */

private val GALLERY_EPIC_COSER_PREFIX_REGEX = Regex("^/en/coser/\\d+/")
private val GALLERY_EPIC_PAGE_COUNT_OVERLAY_REGEX = Regex("(\\d+)\\s*P\\b")

/**
 * Reads the caption block holding `<h3>` + sibling `<p>`, avoiding the cover overlay
 * photo-count `<p>` badge (`56P / 6S`).
 */
internal fun extractCardTitle(card: Element, @Suppress("UNUSED_PARAMETER") link: Element): String {
    val caption = card.selectFirst("h3")?.parent()
    val heading = GalleryUrlUtils.cleanHtmlText(caption?.selectFirst("h3")?.text().orEmpty())
    val subtitle = GalleryUrlUtils.cleanHtmlText(caption?.selectFirst("p")?.text().orEmpty())
    return listOf(heading, subtitle).filter { it.isNotBlank() }.joinToString(" – ")
}

internal fun extractCardPageCount(card: Element, @Suppress("UNUSED_PARAMETER") title: String): Int? =
    GALLERY_EPIC_PAGE_COUNT_OVERLAY_REGEX.find(card.text())?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 }

internal fun extractFeedTotalPages(doc: Document): Int? =
    epicFeedTotalPages(doc.location(), doc.select("a[href]").map { it.absUrl("href").ifBlank { it.attr("href") } })

internal fun epicFeedTotalPages(location: String, links: List<String>): Int? {
    val path = GalleryUrlUtils.parseUri(location)?.rawPath.orEmpty()
    if (path.startsWith("/en/character/")) return 1
    val prefix = GALLERY_EPIC_COSER_PREFIX_REGEX.find(path)?.value ?: "/en/cosplays/"
    return maxPageWithPrefix(location, links, prefix)
}

internal fun extractDirectoryTotalPages(doc: Document): Int? =
    epicDirectoryTotalPages(doc.location(), doc.select("a[href]").map { it.absUrl("href").ifBlank { it.attr("href") } })

internal fun epicDirectoryTotalPages(location: String, links: List<String>): Int? {
    val uri = GalleryUrlUtils.parseUri(location)
    val path = uri?.rawPath.orEmpty()
    if (path.startsWith("/en/parody/") || path.startsWith("/en/parodies")) return 1
    if (path.startsWith("/en/characters")) return maxPageWithPrefix(location, links, "/en/characters/", queryKey = null)
    // A filtered coser grid only paginates within the same `coserName` query; unfiltered pager
    // links (`/en/cosers/N`) describe a different listing.
    val coserName = uri?.let { GalleryUrlUtils.queryParameter(it, "coserName") }
    return maxPageWithPrefix(location, links, "/en/cosers/", queryKey = "coserName", currentQuery = coserName)
}

private fun maxPageWithPrefix(
    location: String,
    links: List<String>,
    prefix: String,
    queryKey: String? = null,
    currentQuery: String? = null,
): Int? {
    val baseUrl = location.ifBlank { GALLERY_EPIC_DESCRIPTOR.baseUrl }
    return links.mapNotNull { href ->
        val resolved = GalleryUrlUtils.resolveAbsoluteUrl(
            href,
            baseUrl,
        ) ?: return@mapNotNull null
        val uri = GalleryUrlUtils.parseUri(resolved) ?: return@mapNotNull null
        val host = uri.host?.lowercase() ?: return@mapNotNull null
        if (!GALLERY_EPIC_DESCRIPTOR.matchesHost(host)) return@mapNotNull null
        if (queryKey != null &&
            !GalleryUrlUtils.queryParameter(uri, queryKey).equals(currentQuery, ignoreCase = true)
        ) return@mapNotNull null
        val candidatePath = uri.rawPath.orEmpty()
        if (!candidatePath.startsWith(prefix)) return@mapNotNull null
        candidatePath.removePrefix(prefix).trim('/').toIntOrNull()?.takeIf { it > 0 }
    }.maxOrNull()
}
