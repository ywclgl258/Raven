package com.raven.app.sites.gallery

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.DirectoryEntry
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.sitespi.HtmlUrlCleaner
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/** GalleryEpic directory URL building and directory document parsing. */

private val GALLERY_EPIC_POSITIVE_NUMERIC_REGEX = Regex("^[1-9]\\d*$")
private val GALLERY_EPIC_SETS_COUNT_REGEX = Regex("(\\d+)\\s*Sets?\\b", RegexOption.IGNORE_CASE)
private val GALLERY_EPIC_SETS_SUFFIX_REGEX = Regex("\\s*[·•]\\s*\\d+\\s*Sets?\\s*$", RegexOption.IGNORE_CASE)

internal fun buildDirectoryUrl(
    baseUrl: String,
    section: String,
    page: Int,
    query: String?,
): String? {
    RustParsers.request(232, {
        text(section)
        int(page)
        text(query.orEmpty())
    }) {
        text().also { require(it.isEmpty() || it.startsWith("/en/")) }
    }?.let { return it.takeIf(String::isNotEmpty)?.let { path -> baseUrl + path } }
    val trimmedSection = section.trim()
    val requestedPage = page.toLong().coerceAtLeast(1L)
    if (trimmedSection.startsWith("series:") || trimmedSection.startsWith("parody:")) {
        if (page > 1) return null
        val id = trimmedSection.substringAfter(':').trim()
        if (!GALLERY_EPIC_POSITIVE_NUMERIC_REGEX.matches(id)) return null
        return "$baseUrl/en/parody/$id"
    }
    if (trimmedSection.equals("parodies", ignoreCase = true)) {
        if (page > 1) return null
        return "$baseUrl/en/parodies"
    }
    if (trimmedSection.equals("characters", ignoreCase = true)) {
        return "$baseUrl/en/characters/$requestedPage"
    }
    if (trimmedSection.startsWith("characters:")) {
        val basePage = trimmedSection.substringAfter(':').trim().toIntOrNull()?.takeIf { it > 0 } ?: 1
        val effectivePage = basePage + requestedPage - 1L
        return "$baseUrl/en/characters/$effectivePage"
    }

    // Support both clean (section="cosers", page, query) and encoded ("cosers:<page>:<query>")
    val effectivePage: Long
    val effectiveQuery: String
    if (trimmedSection.equals("cosers", ignoreCase = true) || trimmedSection.isEmpty()) {
        effectivePage = requestedPage
        effectiveQuery = query?.trim().orEmpty()
    } else if (trimmedSection.startsWith("cosers:")) {
        val parts = trimmedSection.split(':', limit = 3)
        if (parts.size != 3) return null
        val basePage = parts[1].toIntOrNull()?.takeIf { it > 0 } ?: 1
        effectivePage = basePage + requestedPage - 1L
        effectiveQuery = query?.trim()?.takeIf { it.isNotEmpty() } ?: parts[2].trim()
    } else {
        return null
    }

    return if (effectiveQuery.isNotEmpty()) {
        "$baseUrl/en/cosers/$effectivePage?coserName=${HtmlUrlCleaner.encodePathSegment(effectiveQuery)}"
    } else {
        "$baseUrl/en/cosers/$effectivePage"
    }
}

internal fun parseDirectoryDocument(
    doc: Document,
    descriptor: SiteDescriptor,
): List<DirectoryEntry> {
    val baseUrl = doc.location().ifBlank { descriptor.baseUrl }
    val locationPath = GalleryUrlUtils.parseUri(baseUrl)?.rawPath.orEmpty()
    val isParodiesList = locationPath.startsWith("/en/parodies")
    val isCharactersDirectory = locationPath.startsWith("/en/parody/") || locationPath.startsWith("/en/characters")
    val selector = when {
        isParodiesList -> "a[href^=/en/parody/]"
        isCharactersDirectory -> "a[href^=/en/character/]"
        else -> "a[href^=/en/coser/]"
    }

    return doc.select(selector).mapNotNull { anchor ->
        val rawHref = anchor.absUrl("href").ifBlank { anchor.attr("href") }
        val resolved = GalleryUrlUtils.resolveAbsoluteUrl(rawHref, baseUrl) ?: return@mapNotNull null
        val uri = GalleryUrlUtils.parseUri(resolved) ?: return@mapNotNull null
        if (!uri.scheme.equals("https", ignoreCase = true)) return@mapNotNull null
        val host = uri.host?.lowercase() ?: return@mapNotNull null
        if (!descriptor.matchesHost(host)) return@mapNotNull null

        val path = uri.rawPath.orEmpty()
        val (id, kind, labelSelector) = when {
            isParodiesList -> {
                val parodyId = GALLERY_EPIC_PARODY_LINK_REGEX.matchEntire(path)?.groupValues?.get(1) ?: return@mapNotNull null
                Triple("series:$parodyId", SearchScope.TAG, "p")
            }
            isCharactersDirectory -> {
                val charId = GALLERY_EPIC_CHARACTER_LINK_REGEX.matchEntire(path)?.groupValues?.get(1) ?: return@mapNotNull null
                Triple(charId, SearchScope.CHARACTER, "p")
            }
            else -> {
                val coserId = GALLERY_EPIC_COSER_LINK_REGEX.matchEntire(path)?.groupValues?.get(1) ?: return@mapNotNull null
                Triple(coserId, SearchScope.AUTHOR, "h3")
            }
        }

        val rawLabel = GalleryUrlUtils.cleanHtmlText(
            anchor.selectFirst(labelSelector)?.text().orEmpty().ifBlank { anchor.text() },
        )
        val itemCount = GALLERY_EPIC_SETS_COUNT_REGEX.find(rawLabel)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 }
        val label = rawLabel.replace(GALLERY_EPIC_SETS_SUFFIX_REGEX, "").trim()
        if (label.isBlank()) return@mapNotNull null

        val coverImg: Element? = anchor.selectFirst("img")
        val coverUrl = if (coverImg != null) {
            GalleryUrlUtils.extractImgElementUrl(coverImg, baseUrl).orEmpty()
        } else {
            ""
        }

        DirectoryEntry(
            siteId = descriptor.id,
            id = id,
            title = label,
            url = resolved,
            kind = kind,
            subtitle = itemCount?.let { "$it 套图集" }.orEmpty(),
            coverUrl = coverUrl,
            itemCount = itemCount,
        )
    }.distinctBy { it.kind to it.id }
}

internal data class EpicDirectory(
    val entries: List<DirectoryEntry>,
    val totalPages: Int?,
    val explicitlyEmpty: Boolean = false,
)

internal fun GalleryHttpPage.rustDirectory(descriptor: SiteDescriptor): EpicDirectory? {
    if (descriptor.id != GALLERY_EPIC_DESCRIPTOR.id || !RustParsers.available) return null
    val base = location.ifBlank { descriptor.baseUrl }
    val path = GalleryUrlUtils.parseUri(base)?.rawPath.orEmpty()
    val (scope, route) = when {
        path.startsWith("/en/parodies") -> SearchScope.TAG to GALLERY_EPIC_PARODY_LINK_REGEX
        path.startsWith("/en/parody/") || path.startsWith("/en/characters") ->
            SearchScope.CHARACTER to GALLERY_EPIC_CHARACTER_LINK_REGEX
        else -> SearchScope.AUTHOR to GALLERY_EPIC_COSER_LINK_REGEX
    }
    return RustParsers.request(233, {
        text(path)
        text(html)
    }) {
        val header = int()
        val empty = header == EMPTY_GALLERY_LISTING
        val size = if (empty) count(4) else header
        require(size in 0..80_000)
        val nav = List(size) { text() }
        require(!empty || !hasRemaining())
        val entries = buildList {
            while (hasRemaining()) {
                val href = text()
                val title = GalleryUrlUtils.cleanHtmlText(text())
                val count = int().takeIf { it > 0 }
                val cover = imageSources(base).firstOrNull { !GalleryUrlUtils.isLikelyAdOrIconUrl(it) }.orEmpty()
                val url = GalleryUrlUtils.resolveAbsoluteUrl(href, base) ?: continue
                val uri = GalleryUrlUtils.parseUri(url) ?: continue
                if (!uri.scheme.equals("https", true) || !descriptor.matchesHost(uri.host.orEmpty().lowercase())) continue
                val raw = route.matchEntire(uri.rawPath.orEmpty())?.groupValues?.get(1) ?: continue
                val id = if (scope == SearchScope.TAG) "series:$raw" else raw
                if (title.isBlank()) continue
                add(
                    DirectoryEntry(
                        descriptor.id, id, title, url, scope,
                        subtitle = count?.let { "$it 套图集" }.orEmpty(),
                        coverUrl = cover, itemCount = count,
                    ),
                )
            }
        }.distinctBy { it.kind to it.id }
        EpicDirectory(entries, epicDirectoryTotalPages(base, nav), empty)
    }
}
