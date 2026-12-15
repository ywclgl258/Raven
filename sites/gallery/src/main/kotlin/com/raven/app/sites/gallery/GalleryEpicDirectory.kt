package com.raven.app.sites.gallery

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
