package com.raven.app.sites.gallery

import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteException
import com.raven.app.core.sitespi.HtmlUrlCleaner
import java.util.Locale

/** Feed URL construction and feed titles for [WordPressPhotoRoutes]. */
internal fun WordPressPhotoRoutes.resolveFeedUrl(request: FeedRequest): String {
    val page = request.page.coerceAtLeast(1)
    val base = descriptor.baseUrl
    val query = request.query?.trim().orEmpty()
    val category = request.category?.trim().orEmpty()
    val section = request.section?.trim().orEmpty()
    if (section == "models" && descriptor.sections.any { it.id == section && it.isDirectory }) {
        val slug = gallerySlug(category) ?: throw SiteException.Unsupported("无效的模特地址", siteId)
        return "$base/models/$slug/" + if (page > 1) "page/$page/" else ""
    }
    return when (val scheme = config.routeScheme) {
        is PhotoRouteScheme.WordPressPath -> request.rustGalleryUrl(200, base, section, category) {
            text(scheme.searchQueryParam)
            text(scheme.categoryQueryParam.orEmpty())
            text(scheme.popularPath.orEmpty())
            text(scheme.sectionPaths[category].orEmpty())
            text(scheme.sectionPaths[section].orEmpty())
            text(descriptor.sections.firstOrNull { it.id == section }?.category.orEmpty())
        } ?: wordpressPathUrl(scheme, request, page, base, query, category, section)
        is PhotoRouteScheme.QueryParamWithPathSearch -> request.rustGalleryUrl(201, base, section, category) {
            text(scheme.pageQueryParam)
            text(scheme.popularPath)
            text(scheme.categoryPathPrefix)
            text(scheme.searchPathPrefix)
        } ?: queryParamPathUrl(scheme, request, page, base, query, category, section)
        is PhotoRouteScheme.GalleryEpicRoutes ->
            request.rustGalleryUrl(202, base, section, category)
                ?: galleryEpicUrl(request, page, base, query, category, section)
    }
}

private fun WordPressPhotoRoutes.wordpressPathUrl(
    scheme: PhotoRouteScheme.WordPressPath,
    request: FeedRequest,
    page: Int,
    base: String,
    query: String,
    category: String,
    section: String,
): String {
    fun paged(pathSuffix: String, queryString: String): String = buildString {
        append(base)
        if (pathSuffix.isNotEmpty()) {
            append('/')
            append(pathSuffix.trim('/'))
        }
        if (page > 1) append("/page/$page")
        append('/')
        if (queryString.isNotBlank()) append("?$queryString")
    }

    return when {
        request.scope == SearchScope.TAG && query.isNotEmpty() ->
            paged("tag/${tagPathSlug(query)}", "")
        query.isNotEmpty() ->
            paged("", "${scheme.searchQueryParam}=${HtmlUrlCleaner.encodePathSegment(query)}")
        category.isNotEmpty() -> {
            val mappedPath = scheme.sectionPaths[category]
            if (mappedPath != null) {
                paged(mappedPath.trim('/'), "")
            } else if (scheme.categoryQueryParam != null && category.all { it.isDigit() }) {
                paged("", "${scheme.categoryQueryParam}=${HtmlUrlCleaner.encodePathSegment(category)}")
            } else {
                paged("category/${HtmlUrlCleaner.encodePathSegment(category)}", "")
            }
        }
        (section == "popular" || request.sort == FeedSort.POPULAR) && scheme.popularPath != null ->
            paged(scheme.popularPath.trim('/'), "")
        section.isNotEmpty() && section != "latest" -> {
            val mappedPath = scheme.sectionPaths[section]
            if (mappedPath != null) {
                paged(mappedPath.trim('/'), "")
            } else {
                val sectionCategory = descriptor.sections
                    .firstOrNull { it.id == section }
                    ?.category
                    ?.takeIf { it.isNotBlank() }
                if (sectionCategory != null) {
                    paged("category/${HtmlUrlCleaner.encodePathSegment(sectionCategory)}", "")
                } else {
                    paged("", "")
                }
            }
        }
        else -> paged("", "")
    }
}

private fun WordPressPhotoRoutes.queryParamPathUrl(
    scheme: PhotoRouteScheme.QueryParamWithPathSearch,
    request: FeedRequest,
    page: Int,
    base: String,
    query: String,
    category: String,
    section: String,
): String {
    fun queryPaged(pathUrl: String): String =
        if (page <= 1) pathUrl else "$pathUrl?${scheme.pageQueryParam}=$page"

    return when {
        request.scope == SearchScope.TAG && query.isNotEmpty() ->
            queryPaged("$base/tag/${tagPathSlug(query)}")
        query.isNotEmpty() -> {
            val encoded = searchPathSlug(query)
            if (page <= 1) {
                "$base${scheme.searchPathPrefix}$encoded"
            } else {
                "$base${scheme.searchPathPrefix}$encoded/page/$page"
            }
        }
        category.isNotEmpty() ->
            queryPaged("$base${scheme.categoryPathPrefix}${HtmlUrlCleaner.encodePathSegment(category)}")
        section == "popular" || request.sort == FeedSort.POPULAR ->
            queryPaged("$base${scheme.popularPath}")
        section.isNotEmpty() && section != "latest" ->
            queryPaged("$base${scheme.categoryPathPrefix}${HtmlUrlCleaner.encodePathSegment(section)}")
        else -> queryPaged("$base/")
    }
}

private fun WordPressPhotoRoutes.galleryEpicUrl(
    request: FeedRequest,
    page: Int,
    base: String,
    query: String,
    category: String,
    section: String,
): String = when {
    request.scope == SearchScope.AUTHOR -> {
        val raw = query.ifBlank { category }.trim()
        if (PHOTO_ROUTE_NUMERIC_REGEX.matches(raw)) {
            "$base/en/coser/$raw/$page"
        } else if (query.isNotEmpty()) {
            val encoded = HtmlUrlCleaner.encodePathSegment(query)
            "$base/en/cosers/$page?coserName=$encoded"
        } else {
            val id = requirePositiveNumericId(raw)
            "$base/en/coser/$id/$page"
        }
    }
    section == "coser" && category.isNotEmpty() -> {
        val id = requirePositiveNumericId(category)
        "$base/en/coser/$id/$page"
    }
    category.startsWith("coser:") -> {
        val id = requirePositiveNumericId(category.substringAfter(':'))
        "$base/en/coser/$id/$page"
    }
    // Character names are not numeric: browse the shared characters directory and match by name.
    request.scope == SearchScope.CHARACTER -> {
        val raw = query.ifBlank { category }.trim()
        if (PHOTO_ROUTE_NUMERIC_REGEX.matches(raw)) "$base/en/character/$raw" else "$base/en/characters/$page"
    }
    section == "character" && category.isNotEmpty() -> {
        val id = requirePositiveNumericId(category)
        "$base/en/character/$id"
    }
    category.startsWith("character:") -> {
        val id = requirePositiveNumericId(category.substringAfter(':'))
        "$base/en/character/$id"
    }
    category.startsWith("series:") || section.startsWith("series:") -> {
        val raw = if (category.startsWith("series:")) category else section
        val id = requirePositiveNumericId(raw.substringAfter(':'))
        "$base/en/parody/$id"
    }
    section == "parodies" || category == "parodies" ->
        "$base/en/parodies"
    section == "characters" || category == "characters" ->
        "$base/en/characters/$page"
    query.isNotEmpty() -> {
        val encoded = HtmlUrlCleaner.encodePathSegment(query)
        "$base/en/cosers/$page?coserName=$encoded"
    }
    section == "cosers" || category == "cosers" ->
        "$base/en/cosers/$page"
    else -> "$base/en/cosplays/$page"
}

/** Tag archives use lowercase hyphenated slugs on every WordPress route (`/tag/bunny-girl/`). */
private fun tagPathSlug(query: String): String =
    HtmlUrlCleaner.encodePathSegment(
        query.trim().lowercase(Locale.ROOT)
            .replace(TAG_SLUG_SEPARATORS, "-")
            .trim('-'),
    )

/** Path-segment search (`/search/<q>/`) cannot carry a slash; fold it into a space. */
private fun searchPathSlug(query: String): String =
    HtmlUrlCleaner.encodePathSegment(query.trim().replace(SEARCH_PATH_SEPARATORS, " ").trim())

internal fun WordPressPhotoRoutes.feedTitle(request: FeedRequest): String {
    val query = request.query?.trim().orEmpty()
    val category = request.category?.trim().orEmpty()
    val section = request.section?.trim().orEmpty()
    return when {
        request.scope == SearchScope.AUTHOR || section == "coser" || category.startsWith("coser:") -> "模特写真"
        request.scope == SearchScope.CHARACTER || section == "character" || category.startsWith("character:") -> "角色写真"
        category.startsWith("series:") || section.startsWith("series:") -> "作品角色"
        query.isNotEmpty() -> query
        category.isNotEmpty() ->
            descriptor.sections.firstOrNull { it.id == category || it.category == category }?.title ?: "写真分类"
        section == "popular" || (request.sort == FeedSort.POPULAR && FeedSort.POPULAR in descriptor.feedSorts) ->
            descriptor.sections.firstOrNull { it.id == "popular" }?.title ?: "热门写真"
        section == "cosers" -> "Coser 索引"
        section == "parodies" -> "作品系列"
        section == "characters" -> "角色索引"
        section.isNotEmpty() && section != "latest" ->
            descriptor.sections.firstOrNull { it.id == section }?.title ?: "最新写真"
        else -> "最新写真"
    }
}

private fun WordPressPhotoRoutes.requirePositiveNumericId(raw: String): String {
    val trimmed = raw.trim()
    if (!PHOTO_ROUTE_NUMERIC_REGEX.matches(trimmed)) {
        throw SiteException.ParseError("${descriptor.displayName} 编号格式无效", siteId)
    }
    return trimmed
}

private val PHOTO_ROUTE_NUMERIC_REGEX = Regex("^[1-9]\\d*$")
private val TAG_SLUG_SEPARATORS = Regex("[\\s/\\\\?#%]+")
private val SEARCH_PATH_SEPARATORS = Regex("[/\\\\?#]+")
