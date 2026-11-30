package com.raven.app.sites.gallery

import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteException
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.ResolvedLink

/** Maps photo site URLs to feed, directory, and gallery routes. */
internal class WordPressPhotoRoutes(private val config: PhotoSiteConfig) : LinkResolver {
    private val descriptor get() = config.descriptor
    private val siteId get() = descriptor.id

    override fun canHandle(url: String): Boolean {
        val uri = GalleryUrlUtils.parseUri(url) ?: return false
        val scheme = uri.scheme?.lowercase() ?: return false
        if (scheme != "https" && scheme != "http") return false
        if (!uri.rawUserInfo.isNullOrEmpty()) return false
        val host = uri.host?.lowercase() ?: return false
        return descriptor.matchesHost(host)
    }

    override fun canonicalize(url: String): String? {
        if (!canHandle(url)) return null
        val httpsUrl = normalizeToSiteHttps(url) ?: return null
        canonicalizePostUrl(httpsUrl)?.let { return it }
        return httpsUrl
    }

    override fun resolve(url: String): ResolvedLink? {
        if (!canHandle(url)) return null
        val httpsUrl = normalizeToSiteHttps(url) ?: return null
        val uri = GalleryUrlUtils.parseUri(httpsUrl) ?: return null

        // 1. Check post / gallery URL (including optional #flatIndex-contentPage-offset fragment)
        val canonicalPost = canonicalizePostUrl(httpsUrl)
        if (canonicalPost != null) {
            val postId = extractPostId(canonicalPost) ?: return null
            val pageIndex = PhotoPageAddress.decode(descriptor, httpsUrl, ::canonicalizePostUrl)?.flatIndex
            return ResolvedLink.Gallery(
                siteId = siteId,
                id = postId,
                canonicalUrl = canonicalPost,
                pageIndex = pageIndex,
            )
        }

        // 2. Check route-scheme specific feeds & directories
        return resolveNonPostLink(uri, httpsUrl)
    }

    // ---- Route Building & Parsing (Internal / Testable) ----

    fun resolveFeedUrl(request: FeedRequest): String {
        val page = request.page.coerceAtLeast(1)
        val base = descriptor.baseUrl
        val query = request.query?.trim().orEmpty()
        val category = request.category?.trim().orEmpty()
        val section = request.section?.trim().orEmpty()

        return when (val scheme = config.routeScheme) {
            is PhotoRouteScheme.WordPressPath -> {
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

                when {
                    request.scope == SearchScope.TAG && query.isNotEmpty() ->
                        paged("tag/${HtmlUrlCleaner.encodePathSegment(query)}", "")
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

            is PhotoRouteScheme.QueryParamWithPathSearch -> {
                fun queryPaged(pathUrl: String): String =
                    if (page <= 1) pathUrl else "$pathUrl?${scheme.pageQueryParam}=$page"

                when {
                    request.scope == SearchScope.TAG && query.isNotEmpty() -> {
                        val encoded = HtmlUrlCleaner.encodePathSegment(query)
                        queryPaged("$base/tag/$encoded")
                    }
                    query.isNotEmpty() -> {
                        val encoded = HtmlUrlCleaner.encodePathSegment(query)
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

            is PhotoRouteScheme.GalleryEpicRoutes -> {
                when {
                    request.scope == SearchScope.AUTHOR -> {
                        val raw = query.ifBlank { category }.trim()
                        if (POSITIVE_NUMERIC_REGEX.matches(raw)) {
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
                    request.scope == SearchScope.CHARACTER -> {
                        val id = requirePositiveNumericId(query.ifBlank { category })
                        "$base/en/character/$id"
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
            }
        }
    }

    fun feedTitle(request: FeedRequest): String {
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

    fun canonicalizePostUrl(rawUrl: String): String? {
        val uri = GalleryUrlUtils.parseUri(rawUrl) ?: return null
        if (!uri.scheme.equals("https", ignoreCase = true)) return null
        if (!uri.rawUserInfo.isNullOrEmpty()) return null
        val host = uri.host?.lowercase() ?: return null
        if (!descriptor.matchesHost(host)) return null
        val path = uri.rawPath.orEmpty()
        val match = config.postUrlRule.pathRegex.matchEntire(path) ?: return null
        val firstSegment = path.trim('/').substringBefore('/').lowercase()
        if (firstSegment in config.postUrlRule.reservedFirstSegments) return null
        return config.postUrlRule.canonicalBuilder(descriptor.baseUrl, match)
    }

    fun extractPostId(canonicalUrl: String): String? {
        val uri = GalleryUrlUtils.parseUri(canonicalUrl) ?: return null
        val match = config.postUrlRule.pathRegex.matchEntire(uri.rawPath.orEmpty()) ?: return null
        return config.postUrlRule.postIdExtractor(match).takeIf { it.isNotBlank() }
    }

    fun decodePageIdentity(rawUrl: String): PhotoPageIdentity? =
        PhotoPageAddress.decode(descriptor, rawUrl, ::canonicalizePostUrl)

    private fun normalizeToSiteHttps(rawUrl: String): String? {
        val normalized = UrlSanitizer.normalizeHttpsUrl(rawUrl, preserveFragment = true) ?: return null
        val uri = GalleryUrlUtils.parseUri(normalized) ?: return null
        val host = uri.host?.lowercase() ?: return null
        if (!descriptor.matchesHost(host)) return null
        // Preserve defaultHost casing/www prefix consistently
        val portPart = if (uri.port > 0 && uri.port != 443 && uri.port != 80) ":${uri.port}" else ""
        val pathPart = uri.rawPath.orEmpty().ifEmpty { "/" }
        val queryPart = uri.rawQuery?.let { "?$it" }.orEmpty()
        val fragmentPart = uri.rawFragment?.let { "#$it" }.orEmpty()
        return "https://${descriptor.defaultHost}$portPart$pathPart$queryPart$fragmentPart"
    }

    private fun resolveNonPostLink(uri: java.net.URI, httpsUrl: String): ResolvedLink? {
        val path = uri.rawPath.orEmpty()
        val segments = GalleryUrlUtils.pathSegments(uri)
        val queryParams = GalleryUrlUtils.queryParameters(uri)

        return when (val scheme = config.routeScheme) {
            is PhotoRouteScheme.WordPressPath -> {
                val page = extractWpPathPage(segments)
                val searchQuery = queryParams[scheme.searchQueryParam]?.trim()
                if (!searchQuery.isNullOrEmpty()) {
                    return ResolvedLink.Feed(
                        FeedRequest(siteId = siteId, query = searchQuery, page = page),
                    )
                }
                if (segments.size >= 2 && segments[0].equals("category", ignoreCase = true)) {
                    return ResolvedLink.Feed(
                        FeedRequest(siteId = siteId, category = segments[1], page = page),
                    )
                }
                if (segments.size >= 2 && segments[0].equals("tag", ignoreCase = true)) {
                    return ResolvedLink.Feed(
                        FeedRequest(siteId = siteId, query = segments[1], scope = SearchScope.TAG, page = page),
                    )
                }
                val catParam = scheme.categoryQueryParam?.let { queryParams[it]?.trim() }
                if (!catParam.isNullOrEmpty()) {
                    return ResolvedLink.Feed(
                        FeedRequest(siteId = siteId, category = catParam, page = page),
                    )
                }
                val baseSegments = stripWpPageSuffix(segments)
                val popularSegments = scheme.popularPath?.trim('/')?.split('/')?.filter { it.isNotEmpty() }
                if (popularSegments != null && baseSegments.equalsIgnoreCase(popularSegments)) {
                    return ResolvedLink.Feed(
                        FeedRequest(siteId = siteId, section = "popular", sort = FeedSort.POPULAR, page = page),
                    )
                }
                for ((sectionId, mappedPath) in scheme.sectionPaths) {
                    val targetSegments = mappedPath.trim('/').split('/').filter { it.isNotEmpty() }
                    if (targetSegments.isNotEmpty() && baseSegments.equalsIgnoreCase(targetSegments)) {
                        return ResolvedLink.Feed(
                            FeedRequest(siteId = siteId, section = sectionId, category = sectionId, page = page),
                        )
                    }
                }
                if (segments.isEmpty() || (segments.size == 2 && segments[0].equals("page", ignoreCase = true) && segments[1].toIntOrNull() != null)) {
                    return ResolvedLink.Feed(
                        FeedRequest(siteId = siteId, section = "latest", page = page),
                    )
                }
                null
            }

            is PhotoRouteScheme.QueryParamWithPathSearch -> {
                val queryPage = queryParams[scheme.pageQueryParam]?.toIntOrNull()?.takeIf { it > 0 } ?: 1
                if (segments.size >= 2 && segments[0].equals("search", ignoreCase = true)) {
                    val page = extractWpPathPage(segments)
                    return ResolvedLink.Feed(
                        FeedRequest(siteId = siteId, query = segments[1], page = page),
                    )
                }
                if (segments.size >= 2 && segments[0].equals("pages", ignoreCase = true)) {
                    val slug = segments[1]
                    return if (slug.equals("popular", ignoreCase = true)) {
                        ResolvedLink.Feed(
                            FeedRequest(siteId = siteId, section = "popular", sort = FeedSort.POPULAR, page = queryPage),
                        )
                    } else {
                        ResolvedLink.Feed(
                            FeedRequest(siteId = siteId, section = slug, category = slug, page = queryPage),
                        )
                    }
                }
                if (segments.size >= 2 && segments[0].equals("tag", ignoreCase = true)) {
                    return ResolvedLink.Feed(
                        FeedRequest(siteId = siteId, query = segments[1], scope = SearchScope.TAG, page = queryPage),
                    )
                }
                if (segments.isEmpty()) {
                    return ResolvedLink.Feed(
                        FeedRequest(siteId = siteId, section = "latest", page = queryPage),
                    )
                }
                null
            }

            is PhotoRouteScheme.GalleryEpicRoutes -> {
                GALLERY_EPIC_COSERS_REGEX.matchEntire(path)?.let { match ->
                    val page = match.groupValues[1].toIntOrNull()?.takeIf { it > 0 } ?: return null
                    val coserQuery = queryParams["coserName"].orEmpty().trim()
                    val dirSection = "cosers:$page:$coserQuery"
                    return ResolvedLink.Directory(
                        siteId = siteId,
                        section = dirSection,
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
                    return ResolvedLink.Feed(
                        FeedRequest(siteId = siteId, section = "latest", page = page),
                    )
                }
                if (GALLERY_EPIC_HOME_REGEX.matches(path)) {
                    return ResolvedLink.Feed(
                        FeedRequest(siteId = siteId, section = "latest", page = 1),
                    )
                }
                null
            }
        }
    }

    private fun stripWpPageSuffix(segments: List<String>): List<String> {
        val pageIdx = segments.indexOfFirst { it.equals("page", ignoreCase = true) }
        return if (pageIdx >= 0 && pageIdx + 1 < segments.size && segments[pageIdx + 1].toIntOrNull() != null) {
            segments.subList(0, pageIdx)
        } else {
            segments
        }
    }

    private fun List<String>.equalsIgnoreCase(other: List<String>): Boolean =
        size == other.size && indices.all { this[it].equals(other[it], ignoreCase = true) }

    private fun extractWpPathPage(segments: List<String>): Int {
        val pageIdx = segments.indexOfFirst { it.equals("page", ignoreCase = true) }
        if (pageIdx >= 0 && pageIdx + 1 < segments.size) {
            segments[pageIdx + 1].toIntOrNull()?.takeIf { it > 0 }?.let { return it }
        }
        return 1
    }

    private fun requirePositiveNumericId(raw: String): String {
        val trimmed = raw.trim()
        if (!POSITIVE_NUMERIC_REGEX.matches(trimmed)) {
            throw SiteException.ParseError("${descriptor.displayName} 编号格式无效", siteId)
        }
        return trimmed
    }

    private companion object {
        private val POSITIVE_NUMERIC_REGEX = Regex("^[1-9]\\d*$")

        private val GALLERY_EPIC_HOME_REGEX = Regex("^/en/?$")
        private val GALLERY_EPIC_COSERS_REGEX = Regex("^/en/cosers/(\\d+)/?$")
        private val GALLERY_EPIC_COSER_REGEX = Regex("^/en/coser/(\\d+)/(\\d+)/?$")
        private val GALLERY_EPIC_CHARACTER_REGEX = Regex("^/en/character/(\\d+)/?$")
        private val GALLERY_EPIC_CHARACTERS_REGEX = Regex("^/en/characters(?:/(\\d+))?/?$")
        private val GALLERY_EPIC_PARODY_REGEX = Regex("^/en/parody/(\\d+)/?$")
        private val GALLERY_EPIC_PARODIES_REGEX = Regex("^/en/parodies/?$")
        private val GALLERY_EPIC_COSPLAYS_REGEX = Regex("^/en/cosplays/(\\d+)/?$")
    }
}
