package com.raven.app.sites.comic

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId

internal val ComicUrl.isEhWatched: Boolean get() = encodedPath == "/watched" || encodedPath == "/watched/"

private val FeedRequest.favoriteGroup: String?
    get() = category?.removePrefix("favcat-")?.takeIf {
        section == "favorites" && category == "favcat-$it" && it.length == 1 && it[0] in '0'..'9'
    }

internal fun ComicUrl.matchesFavoriteGroup(request: FeedRequest): Boolean =
    request.section != "favorites" || queryParameter("favcat") == request.favoriteGroup

private val publicFeedPaths = setOf("/", "/popular", "/popular/", "/toplist.php")

internal fun ComicUrl.matchesEhFeed(descriptor: SiteDescriptor, section: String?): Boolean =
    descriptor.matchesHost(host) && when (section) {
        "watched" -> isEhWatched
        "favorites" -> encodedPath == "/favorites.php"
        else -> encodedPath in publicFeedPaths
    }

/**
 * Builds E-Hentai/ExHentai gallery-list URLs from feed requests: native discovery surfaces,
 * `f_cats` bitmask categories, language/`advsearch` toggles, and advanced filter parameters.
 * Pure URL logic extracted from [EhSharedEngine].
 */
internal class EhFeedQuery(
    private val descriptor: SiteDescriptor,
    private val siteId: SiteId,
) {
    fun resolveFeedUrl(request: FeedRequest, allowTagExclusions: Boolean = false): String {
        if (request.section.equals("mytags", ignoreCase = true)) {
            throw SiteException.Unsupported("请在站点账号中打开原站标签设置", siteId = siteId)
        }
        val cursorRaw = request.cursor?.trim().orEmpty()
        if (cursorRaw.isNotEmpty()) {
            val cursor = ehParseCursorUrl(cursorRaw)
            if (cursor != null) {
                if (!cursor.matchesEhFeed(descriptor, request.section) || !cursor.matchesFavoriteGroup(request)) {
                    throw SiteException.ParseError("原站翻页地址无效，请刷新列表", siteId = siteId)
                }
                return nativeFeedUrl(request, cursor, fromCursor = true, allowTagExclusions = allowTagExclusions)
                    ?: applyFiltersAndLanguage(cursor, request, fromCursor = true, allowTagExclusions = allowTagExclusions)
            }
            if (cursorRaw.length <= EH_MAX_URL_LENGTH) {
                throw SiteException.ParseError("原站翻页地址无效，请刷新列表", siteId = siteId)
            }
        }

        var builder = ComicUrl.requireParse(descriptor.baseUrl, siteId)
        nativeFeedUrl(request, builder, fromCursor = false, allowTagExclusions = allowTagExclusions)?.let { return it }
        when (request.section) {
            // Native pages that share the standard gallery-list markup.
            "toplist" -> builder = builder.addPathSegment("toplist.php").setQueryParameter("tl", "1")
            "watched" -> builder = builder.addPathSegment("watched")
            "favorites" -> builder = builder.addPathSegment("favorites.php")
            else -> if (isPopularRequest(request)) {
                builder = builder.addPathSegment("popular")
            }
        }

        request.favoriteGroup?.let { builder = builder.setQueryParameter("favcat", it) }
        val categoryKey = EhSharedEngine.resolveCategoryKey(request.category)
            ?: request.section?.takeIf { it in EhSharedEngine.CATEGORIES }
        if (categoryKey != null) {
            builder = builder.setQueryParameter(
                "f_cats",
                EhSharedEngine.computeFCats(categoryKey.toInt()).toString(),
            )
        }

        val initialSearch = buildPrimaryQuery(request)
        if (initialSearch.isNotEmpty()) {
            builder = builder.setQueryParameter("f_search", initialSearch)
        }

        return applyFiltersAndLanguage(builder, request, fromCursor = false, allowTagExclusions = allowTagExclusions)
    }

    internal fun nativeFeedUrl(
        request: FeedRequest, base: ComicUrl, fromCursor: Boolean, allowTagExclusions: Boolean,
    ): String? = RustParsers.request(383, {
        val filters = request.advancedFilters
        val directCategory = EhSharedEngine.resolveCategoryKey(request.category)
            ?: request.section?.takeIf { it in EhSharedEngine.CATEGORIES }
        val prior = base.queryParameter("f_search").takeIf { fromCursor }
        text(request.section.orEmpty())
        flag(isPopularRequest(request))
        flag(fromCursor)
        flag(base.encodedPath == "/")
        flag(prior != null)
        if (prior != null) text(prior)
        text(request.favoriteGroup.orEmpty())
        int(directCategory?.toInt() ?: 0)
        int(if (filters.category.isNullOrBlank()) 0 else EhSharedEngine.resolveCategoryKey(filters.category)?.toInt() ?: -1)
        text(request.query.orEmpty())
        text(request.scope.name)
        flag(allowTagExclusions)
        flag(!filters.copy(excludeTags = emptyList()).isEmpty)
        int(filters.minPages ?: 0)
        int(filters.maxPages ?: 0)
        int(filters.minRating ?: 0)
        strings(EH_SEARCH_NAMESPACES)
        strings(EhSharedEngine.buildLanguageTerms(request.language))
        strings(filters.includeTags)
        strings(filters.excludeTags)
    }) {
        val segment = text()
        require(!fromCursor || segment.isEmpty())
        var url = if (segment.isEmpty()) base else base.addPathSegment(segment)
        while (hasRemaining()) url = url.setQueryParameter(text(), text())
        require(url.matchesEhFeed(descriptor, request.section) && url.matchesFavoriteGroup(request))
        url.toString()
    }

    fun isPopularRequest(request: FeedRequest): Boolean =
        request.section.equals("popular", ignoreCase = true) ||
            (request.sort == FeedSort.POPULAR && request.query.isNullOrBlank() && request.category.isNullOrBlank())

    fun feedHeading(request: FeedRequest): String {
        val category = request.category
        val section = request.section
        val query = request.query
        return when {
            isPopularRequest(request) -> "热门画廊"
            section == "toplist" -> "排行榜"
            section == "watched" -> "我的关注"
            section == "favorites" -> "原站收藏夹"
            !category.isNullOrBlank() -> EhSharedEngine.CATEGORIES[EhSharedEngine.resolveCategoryKey(category)] ?: category
            section != null && section in EhSharedEngine.CATEGORIES -> EhSharedEngine.CATEGORIES[section] ?: "画廊分类"
            !query.isNullOrBlank() -> query
            else -> "最新画廊"
        }
    }

    private fun applyFiltersAndLanguage(
        initialUrl: ComicUrl,
        request: FeedRequest,
        fromCursor: Boolean,
        allowTagExclusions: Boolean,
    ): String {
        var url = initialUrl
        val requestedFilters = request.advancedFilters
        val acceptsExclusions = allowTagExclusions && initialUrl.encodedPath == "/"
        val filters = if (!acceptsExclusions && requestedFilters.excludeTags.isNotEmpty()) {
            requestedFilters.copy(excludeTags = emptyList())
        } else {
            requestedFilters
        }
        validateFilters(filters)

        val primaryQuery = buildPrimaryQuery(request)
        val baseQuery = if (primaryQuery.isNotEmpty()) {
            primaryQuery
        } else if (fromCursor) {
            url.queryParameter("f_search").orEmpty()
        } else {
            ""
        }

        val languageTerms = EhSharedEngine.buildLanguageTerms(request.language)
        val combinedTerms = RustParsers.request(310, {
            text(baseQuery)
            strings(EH_SEARCH_NAMESPACES)
            strings(languageTerms)
            strings(filters.includeTags)
            strings(filters.excludeTags)
        }) { text() } ?: run {
            val includeTerms = filters.includeTags.mapNotNull { formatSearchTag(it, exclude = false) }
            val excludeTerms = filters.excludeTags.mapNotNull { formatSearchTag(it, exclude = true) }
            (tokenizeSearchTerms(baseQuery) + languageTerms + includeTerms + excludeTerms)
                .map(String::trim)
                .filter(String::isNotEmpty)
                .distinct()
                .joinToString(" ")
        }

        if (combinedTerms.isNotEmpty() || url.queryParameter("f_search") != null) {
            url = url.setQueryParameter("f_search", combinedTerms)
        }

        if (request.language != ComicLanguage.ALL) {
            url = url.setQueryParameter("f_sfl", "on")
        }
        val minPages = filters.minPages ?: 0
        val maxPages = filters.maxPages ?: 0
        val minRating = filters.minRating ?: 0
        if (minPages > 0) {
            url = url.setQueryParameter("f_spf", minPages.toString())
        }
        if (maxPages > 0) {
            url = url.setQueryParameter("f_spt", maxPages.toString())
        }
        if (minRating > 0) {
            url = url.setQueryParameter("f_sr", "on")
            url = url.setQueryParameter("f_srdd", minRating.toString())
        }

        val hasDirectCategory = EhSharedEngine.resolveCategoryKey(request.category) != null ||
            (request.section != null && request.section in EhSharedEngine.CATEGORIES)
        if (!filters.category.isNullOrBlank() && !hasDirectCategory) {
            val catKey = EhSharedEngine.resolveCategoryKey(filters.category)
                ?: throw SiteException.Unsupported("不支持的画廊分类：${filters.category}", siteId = siteId)
            url = url.setQueryParameter(
                "f_cats",
                EhSharedEngine.computeFCats(catKey.toInt()).toString(),
            )
        }

        if (!filters.isEmpty) {
            url = url.setQueryParameter("advsearch", "1")
        }

        url = url.setQueryParameter("inline_set", "dm_l")
        return url.toString()
    }

    private fun formatSearchTag(raw: String, exclude: Boolean): String? {
        val cleaned = raw.trim().let { if (exclude) it.removePrefix("-").trim() else it }
        if (cleaned.isEmpty()) return null
        val prefix = if (exclude) "-" else ""
        if (!exclude && cleaned.contains('"')) return cleaned

        val colonIdx = cleaned.indexOf(':')
        val candidateNs = if (colonIdx > 0 && colonIdx < cleaned.lastIndex) {
            cleaned.substring(0, colonIdx).trim().lowercase()
        } else {
            ""
        }
        val ns = candidateNs.takeIf { it in EH_SEARCH_NAMESPACES }.orEmpty()
        val rawValue = if (ns.isNotEmpty()) cleaned.substring(colonIdx + 1).trim() else cleaned
        val normalized = if (exclude) normalizeTagValue(rawValue.removeSurrounding("\"")) else rawValue.removeSurrounding("\"")
        if (normalized.isEmpty()) return null

        val suffix = if (exclude && !normalized.endsWith('$')) "$" else ""
        val valueWithSuffix = "$normalized$suffix"
        val needsQuote = valueWithSuffix.any(Char::isWhitespace) || valueWithSuffix.contains(':')
        val formattedValue = if (needsQuote) "\"$valueWithSuffix\"" else valueWithSuffix
        return if (ns.isNotEmpty()) {
            "$prefix$ns:$formattedValue"
        } else {
            "$prefix$formattedValue"
        }
    }

    private fun normalizeTagValue(raw: String): String {
        val hadDollar = raw.endsWith('$')
        val core = raw.removeSuffix("$").trim().replace(TAG_SEPARATOR_REGEX, " ").trim()
        if (core.isEmpty()) return ""
        return if (hadDollar) "$core$" else core
    }

    private fun buildPrimaryQuery(request: FeedRequest): String {
        val query = request.query?.trim().orEmpty()
        if (query.isEmpty()) return ""
        return when (request.scope) {
            SearchScope.AUTHOR -> {
                val lower = query.lowercase()
                val hasExplicitPrefix = AUTHOR_PREFIXES.any { lower.startsWith(it) }
                if (hasExplicitPrefix) {
                    formatSearchTag(query, exclude = false) ?: query
                } else {
                    "artist:\"${query.replace("\"", "\\\"")}\""
                }
            }
            SearchScope.TAG -> formatSearchTag(query, exclude = false) ?: query
            SearchScope.CHARACTER -> {
                val colonIdx = query.indexOf(':')
                val prefix = if (colonIdx > 0) query.substring(0, colonIdx).trim().lowercase() else ""
                val formatted = formatSearchTag(query, exclude = false) ?: query
                if (prefix in EH_SEARCH_NAMESPACES) formatted else "character:$formatted"
            }
            SearchScope.ALL -> query
        }
    }

    private fun validateFilters(filters: AdvancedSearchFilters) {
        val minP = filters.minPages ?: 0
        val maxP = filters.maxPages ?: 0
        val minR = filters.minRating ?: 0
        if (minP < 0 || maxP < 0 || (minP > 0 && maxP > 0 && minP > maxP)) {
            throw SiteException.ParseError("页数筛选范围无效", siteId = siteId)
        }
        if (minR != 0 && minR !in 1..5) {
            throw SiteException.ParseError("评分筛选必须在 1 到 5 之间", siteId = siteId)
        }
    }

    private fun tokenizeSearchTerms(query: String): List<String> {
        if (query.isBlank()) return emptyList()
        return SEARCH_TOKEN_REGEX.findAll(query).map { it.value.trim() }.filter { it.isNotEmpty() }.toList()
    }

    private companion object {
        private val SEARCH_TOKEN_REGEX = Regex("""-?(?:[^\s"]|"(?:[^"\\]|\\.)*")+""")
        private val TAG_SEPARATOR_REGEX = Regex("[_\\s]+")
        private val AUTHOR_PREFIXES = listOf("artist:", "group:", "uploader:")
        private val EH_SEARCH_NAMESPACES = setOf(
            "artist", "group", "cosplayer", "character", "female", "male", "mixed", "other",
            "parody", "reclass", "language", "studio", "circle", "uploader", "tag", "category",
            "pages", "rating",
        )
    }
}
