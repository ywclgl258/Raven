package com.raven.app.sites.comic

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.DualLanguageMerger
import com.raven.app.core.sitespi.DualMergeStrategy
import com.raven.app.core.sitespi.FeedTitles
import com.raven.app.core.sitespi.StreamSlice

// -------------------------------------------------------------------------
// Core Feed & API Implementation
// -------------------------------------------------------------------------

internal suspend fun NhentaiSitePlugin.executeFeed(
    request: FeedRequest,
    excludeTags: List<String> = emptyList(),
): FeedPage {
    validatePage(request.page)
    if (request.language == ComicLanguage.CHINESE_AND_JAPANESE) {
        return loadDualLanguageFeed(request, excludeTags)
    }
    val url = resolveApiUrl(request, excludeTags)
    val element = try {
        fetchListing(url)
    } catch (error: SiteException.NotFound) {
        if (isSearchApiUrl(url)) return FeedPage(items = emptyList(), title = feedHeading(request))
        throw error
    }
    val cdn = fetchCdn(forceRefresh = false)
    return parseFeed(element, request.page, cdn, feedHeading(request)).withPageRange(request.advancedFilters)
}

private fun FeedPage.withPageRange(filters: AdvancedSearchFilters): FeedPage {
    val min = filters.minPages?.takeIf { it > 0 } ?: 1
    val max = filters.maxPages?.takeIf { it > 0 } ?: Int.MAX_VALUE
    if (filters.minPages == null && filters.maxPages == null) return this
    return copy(items = items.filter { it.pageCount?.let { pages -> pages in min..max } == true })
}

internal suspend fun NhentaiSitePlugin.loadDualLanguageFeed(
    request: FeedRequest,
    excludeTags: List<String>,
): FeedPage {
    val isPopular = isPopularSection(request) ||
        isPopularWeekSection(request) ||
        request.sort == FeedSort.POPULAR ||
        request.sort == FeedSort.TRENDING
    val strategy = if (isPopular) DualMergeStrategy.INTERLEAVED else DualMergeStrategy.DESCENDING_NUMERIC_ID

    suspend fun fetchStreamSlice(language: ComicLanguage, page: Int, excludeChinese: Boolean): StreamSlice<MediaItem> {
        val baseReq = request.copy(language = language, page = page, cursor = null)
        val finalUrl = resolveApiUrl(baseReq, excludeTags, excludeChinese)
        return dualStreamPageCache.getOrPutSuspend(finalUrl) {
            val element = try {
                fetchListing(finalUrl)
            } catch (error: SiteException.NotFound) {
                if (isSearchApiUrl(finalUrl)) return@getOrPutSuspend StreamSlice(items = emptyList(), hasNext = false)
                throw error
            }
            val cdn = fetchCdn(forceRefresh = false)
            val parsed = parseFeed(element, page, cdn, feedHeading(request)).withPageRange(request.advancedFilters)
            StreamSlice(items = parsed.items, hasNext = parsed.hasMore)
        }
    }

    val merged = DualLanguageMerger.merge(
        cursorRaw = request.cursor,
        pageSize = NhentaiSitePlugin.DUAL_MERGE_PAGE_SIZE,
        strategy = strategy,
        idOf = { it.id },
        fetchStreamA = { p -> fetchStreamSlice(ComicLanguage.CHINESE, p, excludeChinese = false) },
        fetchStreamB = { p -> fetchStreamSlice(ComicLanguage.JAPANESE, p, excludeChinese = true) },
    )

    return FeedPage(
        items = merged.items,
        nextPage = if (merged.hasMore) request.page + 1 else null,
        nextCursor = merged.nextCursor,
        hasMore = merged.hasMore,
        title = feedHeading(request),
    )
}

internal fun NhentaiSitePlugin.resolveApiUrl(
    request: FeedRequest,
    excludeTags: List<String> = emptyList(),
    excludeChinese: Boolean = false,
): String {
    validatePage(request.page)
    val filters = request.advancedFilters
    val minPages = filters.minPages ?: 0
    val maxPages = filters.maxPages ?: 0
    if (minPages < 0 || maxPages < 0 || (minPages > 0 && maxPages > 0 && minPages > maxPages)) {
        throw SiteException.ParseError("页数筛选范围无效", siteId = SiteId.NHENTAI)
    }

    val categoryValue = request.category?.trim()?.takeIf { it.isNotEmpty() }
        ?: request.section?.takeIf { it in NhentaiSitePlugin.CATEGORIES }
        ?: filters.category?.trim()?.takeIf { it.isNotEmpty() }
    val languageTerm = request.language.languageKeys().firstOrNull()?.let { "language:$it" }.orEmpty()

    val base = ComicUrl.requireParse("${descriptor.baseUrl}/api/v2", SiteId.NHENTAI)
    RustParsers.request(389, {
        int(request.page)
        text(request.query.orEmpty())
        text(request.scope.name)
        text(request.section.orEmpty())
        text(categoryValue?.let { NhentaiSitePlugin.normalizeCategory(it) }.orEmpty())
        text(request.sort.name)
        flag(excludeChinese)
        int(minPages)
        int(maxPages)
        strings(NhentaiSitePlugin.NHENTAI_NAMESPACES)
        strings(listOf(languageTerm))
        strings(filters.includeTags)
        strings(excludeTags)
    }) { feedRoute(base) }?.let { return it }
    val primaryQuery = buildQueryTerm(request)
    val terms = buildList {
        if (primaryQuery.isNotEmpty()) add(primaryQuery)
        if (categoryValue != null) {
            val normalizedCategory = NhentaiSitePlugin.normalizeCategory(categoryValue)
            add(formatNhentaiTag("category:$normalizedCategory", exclude = false) ?: "category:$normalizedCategory")
        }
        if (languageTerm.isNotEmpty()) add(languageTerm)
        filters.includeTags.mapNotNull { formatNhentaiTag(it, exclude = false) }.forEach(::add)
        excludeTags.mapNotNull { formatNhentaiTag(it, exclude = true) }.forEach(::add)
        if (minPages > 0) add("pages:>=$minPages")
        if (maxPages > 0) add("pages:<=$maxPages")
    }.distinct().joinToString(" ")

    val popularSection = isPopularSection(request)
    val popularWeekSection = isPopularWeekSection(request)
    return when {
        popularSection && terms.isEmpty() -> {
            base.addPathSegments("galleries/popular").toString()
        }
        terms.isNotEmpty() || popularWeekSection || request.sort == FeedSort.POPULAR || request.sort == FeedSort.TRENDING -> {
            val sortParam = when {
                popularWeekSection -> "popular-week"
                popularSection || request.sort == FeedSort.TRENDING -> "popular-today"
                request.sort == FeedSort.POPULAR -> "popular"
                else -> "date"
            }
            val term = terms.ifEmpty { "pages:>0" }
            val url = base.addPathSegment("search")
                .addQueryParameter("query", term)
                .addQueryParameter("sort", sortParam)
                .addQueryParameter("page", request.page.toString())
            if (excludeChinese) url.setQueryParameter("query", "$term -language:chinese").toString() else url.toString()
        }
        else -> {
            base.addPathSegment("galleries")
                .addQueryParameter("page", request.page.toString())
                .toString()
        }
    }
}

internal fun NhentaiSitePlugin.formatNhentaiTag(raw: String, exclude: Boolean): String? {
    val cleaned = raw.trim().let { if (exclude) it.removePrefix("-").trim() else it }
    if (cleaned.isEmpty()) return null
    val prefix = if (exclude) "-" else ""
    if (!exclude && cleaned.contains('"')) return cleaned

    val colonIdx = cleaned.indexOf(':')
    val hasNs = colonIdx > 0 && colonIdx < cleaned.lastIndex
    val rawNs = if (hasNs) cleaned.substring(0, colonIdx).trim().lowercase() else ""
    val rawValue = if (hasNs) cleaned.substring(colonIdx + 1).trim() else cleaned
    val normalizedVal = rawValue.removeSurrounding("\"").replace(NhentaiSitePlugin.TAG_SEPARATOR_REGEX, " ").trim()
    if (normalizedVal.isEmpty()) return null

    val targetNs = if (rawNs in NhentaiSitePlugin.NHENTAI_NAMESPACES) rawNs else "tag"
    return if (normalizedVal.any(Char::isWhitespace)) {
        "$prefix$targetNs:\"$normalizedVal\""
    } else {
        "$prefix$targetNs:$normalizedVal"
    }
}

internal fun NhentaiSitePlugin.buildQueryTerm(request: FeedRequest): String {
    val raw = request.query?.trim().orEmpty()
    if (raw.isEmpty()) return ""
    return when (request.scope) {
        SearchScope.AUTHOR -> formatScopedQuery(defaultPrefix = "artist", raw = raw)
        SearchScope.CHARACTER -> formatScopedQuery(defaultPrefix = "character", raw = raw)
        SearchScope.TAG -> formatScopedQuery(defaultPrefix = "tag", raw = raw)
        SearchScope.ALL -> raw
    }
}

internal fun NhentaiSitePlugin.formatScopedQuery(defaultPrefix: String, raw: String): String {
    val cleaned = raw.replace("\"", "").trim()
    val colonIdx = cleaned.indexOf(':')
    if (colonIdx > 0 && colonIdx < cleaned.lastIndex) {
        val ns = cleaned.substring(0, colonIdx).trim().lowercase()
        val value = normalizeScopedValue(ns, cleaned.substring(colonIdx + 1).trim())
        if (ns in NhentaiSitePlugin.NHENTAI_NAMESPACES) {
            return if (value.any(Char::isWhitespace)) "$ns:\"$value\"" else "$ns:$value"
        }
        if (ns == "female" || ns == "male") {
            return "tag:\"$value\""
        }
    }
    val value = normalizeScopedValue(defaultPrefix, cleaned)
    return "$defaultPrefix:\"$value\""
}

/** Tag filters use spaces (`tag:"big breasts"`); artist/character/group names keep underscores. */
private fun normalizeScopedValue(namespace: String, value: String): String =
    if (namespace == "tag") value.replace(NhentaiSitePlugin.TAG_SEPARATOR_REGEX, " ").trim() else value

internal fun NhentaiSitePlugin.isSearchApiUrl(url: String): Boolean =
    ComicUrl.parse(url)?.encodedPath?.trimEnd('/')?.endsWith("/api/v2/search") == true

internal fun NhentaiSitePlugin.isPopularSection(request: FeedRequest): Boolean =
    request.section.equals("popular", ignoreCase = true)

internal fun NhentaiSitePlugin.isPopularWeekSection(request: FeedRequest): Boolean =
    request.section.equals("popular_week", ignoreCase = true)

internal fun NhentaiSitePlugin.feedHeading(request: FeedRequest): String = when {
    isPopularSection(request) -> "今日热门"
    isPopularWeekSection(request) -> "本周热门"
    else -> FeedTitles.categoryTitle(request.category, NhentaiSitePlugin.CATEGORIES)
        ?: FeedTitles.knownSectionTitle(request.section, NhentaiSitePlugin.CATEGORIES)
        ?: request.query?.takeIf { it.isNotBlank() }
        ?: "最新画廊"
}

internal fun NhentaiSitePlugin.validatePage(page: Int) {
    if (page !in 1..NhentaiSitePlugin.MAX_PAGE) {
        throw SiteException.ParseError("页码无效：$page", siteId = SiteId.NHENTAI)
    }
}
