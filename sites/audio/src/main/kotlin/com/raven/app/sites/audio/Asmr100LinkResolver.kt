package com.raven.app.sites.audio

import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.SearchScope
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.ResolvedLink
import java.util.Locale

/** Work-ID extraction and share-link resolution for ASMR Online URLs. */
internal object Asmr100LinkResolver {

    private val dslTagRegex = Regex("^\\\$tag:([^\\\$]+)\\\$$", RegexOption.IGNORE_CASE)
    private val dslVaRegex = Regex("^\\\$va:([^\\\$]+)\\\$$", RegexOption.IGNORE_CASE)
    private val dslCircleRegex = Regex("^\\\$circle:([^\\\$]+)\\\$$", RegexOption.IGNORE_CASE)

    private const val RELEASE_ORDER_PARAM = "release"

    /** ASMR Online 的排序参数到 [FeedSort] 的映射；未收录的参数一律按最新处理。 */
    private val ORDER_PARAM_SORTS: Map<String, FeedSort> = mapOf(
        "dl_count" to FeedSort.POPULAR,
        "rate_average_2dp" to FeedSort.RATING,
        "rate_count" to FeedSort.TRENDING,
        "review_count" to FeedSort.LIKES,
        "duration" to FeedSort.DURATION,
        "random" to FeedSort.RANDOM,
        "betterrandom" to FeedSort.RANDOM,
    )

    fun extractWorkId(raw: String): String? {
        if (raw.isBlank()) return null
        val candidate = if (raw.startsWith("/")) "${Asmr100QueryBuilder.BASE_URL.trimEnd('/')}$raw" else raw.trim()
        val uri = UrlSanitizer.parseUriOrNull(candidate) ?: return null
        val host = uri.host?.lowercase(Locale.ROOT) ?: return null
        if (!Asmr100QueryBuilder.DESCRIPTOR.matchesHost(host)) return null
        val path = uri.rawPath.orEmpty()
        Asmr100WorkParsers.workPathRegex.find(path)?.let { return it.groupValues[1].uppercase(Locale.ROOT) }
        val last = path.trimEnd('/').substringAfterLast('/')
        if (Asmr100WorkParsers.workIdOnlyRegex.containsMatchIn(last)) return last.uppercase(Locale.ROOT)
        return null
    }

    fun resolveShareLink(url: String): ResolvedLink? {
        val host = UrlSanitizer.extractHost(url) ?: return null
        if (!Asmr100QueryBuilder.DESCRIPTOR.matchesHost(host)) return null
        extractWorkId(url)?.let { workId ->
            return ResolvedLink.Audio(
                siteId = Asmr100QueryBuilder.SITE_ID,
                id = workId,
                canonicalUrl = "${Asmr100QueryBuilder.BASE_URL}/work/$workId",
            )
        }
        val uri = UrlSanitizer.parseUriOrNull(url) ?: return null
        val path = uri.rawPath.orEmpty().trimEnd('/').lowercase(Locale.ROOT)
        return when {
            path == "/tags" || path.endsWith("/tags") -> ResolvedLink.Directory(
                siteId = Asmr100QueryBuilder.SITE_ID,
                section = Asmr100QueryBuilder.DIR_TAGS,
                canonicalUrl = "${Asmr100QueryBuilder.BASE_URL}/tags",
            )
            path == "/vas" || path.endsWith("/vas") -> ResolvedLink.Directory(
                siteId = Asmr100QueryBuilder.SITE_ID,
                section = Asmr100QueryBuilder.DIR_VAS,
                canonicalUrl = "${Asmr100QueryBuilder.BASE_URL}/vas",
            )
            path == "/circles" || path.endsWith("/circles") -> ResolvedLink.Directory(
                siteId = Asmr100QueryBuilder.SITE_ID,
                section = Asmr100QueryBuilder.DIR_CIRCLES,
                canonicalUrl = "${Asmr100QueryBuilder.BASE_URL}/circles",
            )
            path == "/popular" || path.endsWith("/popular") ||
                path == "/recommend" || path.endsWith("/recommend") ->
                resolveRecommenderShareLink(path, uri.rawQuery.orEmpty())
            path == "/works" || path.endsWith("/works") || path.isEmpty() ->
                resolveWorksShareLink(path, uri.rawQuery.orEmpty())
            else -> null
        }
    }

    /** `/popular` and `/recommend` share links -> recommender feed request. */
    private fun resolveRecommenderShareLink(path: String, rawQuery: String): ResolvedLink {
        val targetSection = if (path == "/recommend" || path.endsWith("/recommend")) {
            Asmr100QueryBuilder.SECTION_RECOMMEND
        } else {
            Asmr100QueryBuilder.SECTION_RECOMMENDER
        }
        val params = parseQuery(rawQuery)
        val keyword = params["keyword"]?.trim()?.takeIf { it.isNotEmpty() }
        val subtitle = params["subtitle"] == "1" || params["subtitle"].equals("true", ignoreCase = true)
        val page = params["page"]?.toIntOrNull()?.coerceAtLeast(1) ?: 1
        val (resolvedQuery, resolvedScope) = parseKeywordScope(keyword)
        return ResolvedLink.Feed(
            FeedRequest(
                siteId = Asmr100QueryBuilder.SITE_ID,
                section = targetSection,
                category = if (subtitle) Asmr100QueryBuilder.SECTION_SUBTITLED else null,
                sort = FeedSort.TRENDING,
                page = page,
                query = resolvedQuery,
                scope = resolvedScope,
            ),
        )
    }

    /** `/works` (or site root) share links -> works feed, honoring `$tag:` / `$va:` / `$circle:` keyword DSL. */
    private fun resolveWorksShareLink(path: String, rawQuery: String): ResolvedLink? {
        val params = parseQuery(rawQuery)
        val keyword = params["keyword"]?.trim()?.takeIf { it.isNotEmpty() }
        val subtitle = params["subtitle"] == "1" || params["subtitle"].equals("true", ignoreCase = true)
        val sort = mapOrderParamToSort(params["order"], params["sort"])
        val page = params["page"]?.toIntOrNull()?.coerceAtLeast(1) ?: 1

        if (keyword != null) {
            dslTagRegex.matchEntire(keyword)?.let { match ->
                return ResolvedLink.Feed(
                    FeedRequest(
                        siteId = Asmr100QueryBuilder.SITE_ID,
                        query = match.groupValues[1],
                        scope = SearchScope.TAG,
                        category = if (subtitle) Asmr100QueryBuilder.SECTION_SUBTITLED else null,
                        sort = sort,
                        page = page,
                    ),
                )
            }
            dslVaRegex.matchEntire(keyword)?.let { match ->
                return ResolvedLink.Feed(
                    FeedRequest(
                        siteId = Asmr100QueryBuilder.SITE_ID,
                        query = "${Asmr100QueryBuilder.VA_PREFIX}${match.groupValues[1]}",
                        scope = SearchScope.AUTHOR,
                        category = if (subtitle) Asmr100QueryBuilder.SECTION_SUBTITLED else null,
                        sort = sort,
                        page = page,
                    ),
                )
            }
            dslCircleRegex.matchEntire(keyword)?.let { match ->
                return ResolvedLink.Feed(
                    FeedRequest(
                        siteId = Asmr100QueryBuilder.SITE_ID,
                        query = "${Asmr100QueryBuilder.CIRCLE_PREFIX}${match.groupValues[1]}",
                        scope = SearchScope.AUTHOR,
                        category = if (subtitle) Asmr100QueryBuilder.SECTION_SUBTITLED else null,
                        sort = sort,
                        page = page,
                    ),
                )
            }
        }
        if (path == "/works" || path.endsWith("/works") || keyword != null || subtitle) {
            return ResolvedLink.Feed(
                FeedRequest(
                    siteId = Asmr100QueryBuilder.SITE_ID,
                    query = keyword,
                    section = if (subtitle) {
                        Asmr100QueryBuilder.SECTION_SUBTITLED
                    } else {
                        Asmr100QueryBuilder.SECTION_LATEST
                    },
                    category = if (subtitle) Asmr100QueryBuilder.SECTION_SUBTITLED else null,
                    sort = sort,
                    page = page,
                ),
            )
        }
        return null
    }

    private fun parseKeywordScope(keyword: String?): Pair<String?, SearchScope> {
        if (keyword == null) return null to SearchScope.ALL
        dslTagRegex.matchEntire(keyword)?.let { match ->
            return match.groupValues[1] to SearchScope.TAG
        }
        dslVaRegex.matchEntire(keyword)?.let { match ->
            return "${Asmr100QueryBuilder.VA_PREFIX}${match.groupValues[1]}" to SearchScope.AUTHOR
        }
        dslCircleRegex.matchEntire(keyword)?.let { match ->
            return "${Asmr100QueryBuilder.CIRCLE_PREFIX}${match.groupValues[1]}" to SearchScope.AUTHOR
        }
        return keyword to SearchScope.ALL
    }

    private fun mapOrderParamToSort(order: String?, sort: String?): FeedSort {
        val key = order?.lowercase(Locale.ROOT)
        if (key == RELEASE_ORDER_PARAM) {
            return if (sort.equals("asc", ignoreCase = true)) FeedSort.OLDEST else FeedSort.NEWEST
        }
        return ORDER_PARAM_SORTS[key] ?: FeedSort.NEWEST
    }

    fun parseQuery(rawQuery: String): Map<String, String> =
        if (rawQuery.isBlank()) emptyMap()
        else HtmlUrlCleaner.parseQueryPairs(rawQuery).filter { it.first.isNotEmpty() }.toMap()
}
