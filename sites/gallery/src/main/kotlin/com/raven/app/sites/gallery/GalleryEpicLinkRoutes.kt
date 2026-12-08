package com.raven.app.sites.gallery

import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.SearchScope
import com.raven.app.core.sitespi.ResolvedLink

/** GalleryEpic path link resolution for [WordPressPhotoRoutes]. */
internal fun WordPressPhotoRoutes.resolveGalleryEpicLink(
    path: String,
    queryParams: Map<String, String>,
    httpsUrl: String,
): ResolvedLink? {
    GALLERY_EPIC_COSERS_REGEX.matchEntire(path)?.let { match ->
        val page = match.groupValues[1].toIntOrNull()?.takeIf { it > 0 } ?: return null
        val coserQuery = queryParams["coserName"].orEmpty().trim()
        return ResolvedLink.Directory(
            siteId = siteId,
            section = "cosers:$page:$coserQuery",
            canonicalUrl = httpsUrl,
        )
    }
    GALLERY_EPIC_COSER_REGEX.matchEntire(path)?.let { match ->
        val coserId = match.groupValues[1]
        val page = match.groupValues[2].toIntOrNull()?.takeIf { it > 0 } ?: return null
        return ResolvedLink.Feed(
            FeedRequest(
                siteId = siteId,
                section = "coser",
                category = coserId,
                query = coserId,
                scope = SearchScope.AUTHOR,
                page = page,
            ),
        )
    }
    GALLERY_EPIC_CHARACTER_REGEX.matchEntire(path)?.let { match ->
        val charId = match.groupValues[1]
        return ResolvedLink.Feed(
            FeedRequest(
                siteId = siteId,
                section = "character",
                category = charId,
                query = charId,
                scope = SearchScope.CHARACTER,
                page = 1,
            ),
        )
    }
    GALLERY_EPIC_PARODY_REGEX.matchEntire(path)?.let { match ->
        val parodyId = match.groupValues[1]
        return ResolvedLink.Directory(
            siteId = siteId,
            section = "series:$parodyId",
            canonicalUrl = "${descriptor.baseUrl}/en/parody/$parodyId",
        )
    }
    if (GALLERY_EPIC_PARODIES_REGEX.matches(path)) {
        return ResolvedLink.Directory(
            siteId = siteId,
            section = "parodies",
            canonicalUrl = "${descriptor.baseUrl}/en/parodies",
        )
    }
    GALLERY_EPIC_CHARACTERS_REGEX.matchEntire(path)?.let { match ->
        val page = match.groupValues[1].toIntOrNull()?.takeIf { it > 0 } ?: 1
        return ResolvedLink.Directory(
            siteId = siteId,
            section = if (page > 1) "characters:$page" else "characters",
            canonicalUrl = "${descriptor.baseUrl}/en/characters/$page",
        )
    }
    GALLERY_EPIC_COSPLAYS_REGEX.matchEntire(path)?.let { match ->
        val page = match.groupValues[1].toIntOrNull()?.takeIf { it > 0 } ?: return null
        return ResolvedLink.Feed(FeedRequest(siteId = siteId, section = "latest", page = page))
    }
    if (GALLERY_EPIC_HOME_REGEX.matches(path)) {
        return ResolvedLink.Feed(FeedRequest(siteId = siteId, section = "latest", page = 1))
    }
    return null
}

private val GALLERY_EPIC_HOME_REGEX = Regex("^/en/?$")
private val GALLERY_EPIC_COSERS_REGEX = Regex("^/en/cosers/(\\d+)/?$")
private val GALLERY_EPIC_COSER_REGEX = Regex("^/en/coser/(\\d+)/(\\d+)/?$")
private val GALLERY_EPIC_CHARACTER_REGEX = Regex("^/en/character/(\\d+)/?$")
private val GALLERY_EPIC_CHARACTERS_REGEX = Regex("^/en/characters(?:/(\\d+))?/?$")
private val GALLERY_EPIC_PARODY_REGEX = Regex("^/en/parody/(\\d+)/?$")
private val GALLERY_EPIC_PARODIES_REGEX = Regex("^/en/parodies/?$")
private val GALLERY_EPIC_COSPLAYS_REGEX = Regex("^/en/cosplays/(\\d+)/?$")
