package com.raven.app.sites.video

import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.SearchScope
import com.raven.app.core.sitespi.HtmlUrlCleaner
import java.util.Locale

/**
 * Rule34Video feed URL construction and sort-parameter mapping.
 */
internal val FeedRequest.isR34vRecommendation: Boolean
    get() = query.isNullOrBlank() && category.isNullOrBlank() &&
        (section?.trim() == "foryou" || section?.trim() == "for-you")

internal object R34vRoutes {
    val accountPaths = mapOf("favorites" to "videos", "watch-later" to "videos-watch-later")
    private val tagSeparatorRegex = Regex("[_\\-\\s]+")
    private val searchTermRegex = Regex("""(?:[^\s"]|"[^"]*")+""")
    private val slugWhitespaceRegex = Regex("\\s+")

    private fun slugify(raw: String): String =
        raw.trim().lowercase(Locale.ROOT).replace(slugWhitespaceRegex, "-")

    fun resolveFeedUrl(request: FeedRequest, baseUrl: String = R34vSitePlugin.BASE_URL): String {
        val page = request.page.coerceAtLeast(1)
        val query = request.query?.trim().orEmpty()
        val category = request.category?.trim().orEmpty()
        val section = request.section?.trim().orEmpty()

        accountPaths[section]?.let { folder ->
            val suffix = if (page == 1) "" else "$page/"
            return "${baseUrl.trimEnd('/')}/my/favourites/$folder/$suffix"
        }
        VideoFeedRoute.R34v.url(request, baseUrl)?.let { return it }
        var isSearch = false
        var isForYou = false
        var effectiveSort = request.sort
        val formattedIncludes = formatIncludeTags(request.advancedFilters.includeTags)
        val path = when {
            query.isNotEmpty() -> {
                when (request.scope) {
                    SearchScope.ALL -> {
                        isSearch = true
                        val combinedQuery = appendIncludeTags(query, formattedIncludes)
                        "/search/${HtmlUrlCleaner.encodePathSegment(combinedQuery)}/"
                    }
                    SearchScope.TAG, SearchScope.CHARACTER -> {
                        if (formattedIncludes.isNotEmpty()) {
                            isSearch = true
                            val tagAnchor = normalizeSearchTerm(query)?.let { term ->
                                if (term.any(Char::isWhitespace)) "\"$term\"" else term
                            } ?: query
                            val combinedQuery = appendIncludeTags(tagAnchor, formattedIncludes)
                            "/search/${HtmlUrlCleaner.encodePathSegment(combinedQuery)}/"
                        } else {
                            "/tags/${HtmlUrlCleaner.encodePathSegment(slugify(query))}/"
                        }
                    }
                    SearchScope.AUTHOR -> "/models/${HtmlUrlCleaner.encodePathSegment(slugify(query))}/"
                }
            }
            category.isNotEmpty() -> "/categories/${HtmlUrlCleaner.encodePathSegment(category)}/"
            section.startsWith("channel:") -> {
                val slug = section.removePrefix("channel:").trim()
                "/channels/${HtmlUrlCleaner.encodePathSegment(slug)}/"
            }
            request.isR34vRecommendation -> {
                isForYou = true
                "/for-you/"
            }
            formattedIncludes.isNotEmpty() -> {
                isSearch = true
                if (effectiveSort == FeedSort.DEFAULT || effectiveSort == FeedSort.RELEVANCE) {
                    effectiveSort = when (section) {
                        "popular", "most-popular" -> FeedSort.VIEWS
                        "rated", "top-rated" -> FeedSort.RATING
                        else -> FeedSort.NEWEST
                    }
                }
                val combinedQuery = formattedIncludes.joinToString(" ")
                "/search/${HtmlUrlCleaner.encodePathSegment(combinedQuery)}/"
            }
            section == "popular" || section == "most-popular" -> "/most-popular/"
            section == "rated" || section == "top-rated" -> "/top-rated/"
            else -> "/latest-updates/"
        }

        val pageSuffix = if (page > 1 && !isForYou) "$page/" else ""
        val sortParam = sortToParam(effectiveSort)
        val sortPart = if (sortParam.isNotEmpty() && (effectiveSort != FeedSort.NEWEST || isSearch)) {
            "?sort_by=$sortParam"
        } else {
            ""
        }
        return "${baseUrl.trimEnd('/')}$path$pageSuffix$sortPart"
    }

    private fun normalizeSearchTerm(raw: String): String? {
        val cleaned = raw.trim().removePrefix("-").trim().replace("\"", "")
        if (cleaned.isEmpty()) return null
        val bare = cleaned.substringAfter(':', cleaned).trim()
            .replace(tagSeparatorRegex, " ")
            .trim()
        return bare.takeIf { it.isNotEmpty() }
    }

    private fun formatIncludeTags(includeTags: List<String>): List<String> {
        if (includeTags.isEmpty()) return emptyList()
        return includeTags.mapNotNull { raw ->
            val bare = normalizeSearchTerm(raw) ?: return@mapNotNull null
            if (bare.any { it.code > 0x7F }) return@mapNotNull null
            if (bare.any(Char::isWhitespace)) "\"$bare\"" else bare
        }.distinctBy { it.lowercase() }
    }

    private fun appendIncludeTags(query: String, formattedIncludes: List<String>): String {
        if (formattedIncludes.isEmpty()) return query
        val terms = searchTermRegex.findAll(query).map { it.value }.toList()
        val pending = formattedIncludes.filterNot { tag -> terms.any { it.equals(tag, ignoreCase = true) } }
        return if (pending.isEmpty()) query else "$query ${pending.joinToString(" ")}"
    }

    private fun sortToParam(sort: FeedSort): String = when (sort) {
        FeedSort.NEWEST -> "post_date"
        FeedSort.VIEWS -> "video_viewed"
        FeedSort.VIEWS_TODAY -> "video_viewed_today"
        FeedSort.VIEWS_WEEK -> "video_viewed_week"
        FeedSort.VIEWS_MONTH -> "video_viewed_month"
        FeedSort.POPULAR -> "video_viewed_week"
        FeedSort.LIKES -> "most_favourited"
        FeedSort.RATING -> "rating"
        FeedSort.DURATION -> "duration"
        FeedSort.RANDOM -> "pseudo_rand"
        FeedSort.RELEVANCE, FeedSort.DEFAULT, FeedSort.TRENDING, FeedSort.OLDEST -> ""
    }

    internal fun parseSortParam(raw: String?): FeedSort = when (raw?.lowercase()) {
        "post_date" -> FeedSort.NEWEST
        "video_viewed" -> FeedSort.VIEWS
        "video_viewed_today" -> FeedSort.VIEWS_TODAY
        "video_viewed_week" -> FeedSort.VIEWS_WEEK
        "video_viewed_month" -> FeedSort.VIEWS_MONTH
        "most_favourited" -> FeedSort.LIKES
        "rating" -> FeedSort.RATING
        "duration" -> FeedSort.DURATION
        "pseudo_rand" -> FeedSort.RANDOM
        else -> FeedSort.DEFAULT
    }
}
