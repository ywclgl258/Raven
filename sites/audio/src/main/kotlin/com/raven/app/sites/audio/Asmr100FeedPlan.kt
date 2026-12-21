package com.raven.app.sites.audio

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal sealed interface Asmr100FeedPlan {
    /** User supplied an empty/blank DSL query (e.g. `$$$` or `$tag:$`); return an empty page without network I/O. */
    data object Empty : Asmr100FeedPlan

    /** Cacheable `GET /api/works?...` for plain catalog listings without DSL tokens. */
    data class WorksGet(val url: String) : Asmr100FeedPlan

    /** Official `POST /api/recommender/popular` (热门作品) endpoint supporting Kikoeru DSL keyword & subtitle filters. */
    data class PopularPost(val body: JsonObject) : Asmr100FeedPlan

    /** Official `POST /api/recommender/recommend-for-user` (推荐作品) endpoint supporting `recommenderUuid`, DSL keyword & subtitle filters. */
    data class RecommendForUserPost(val body: JsonObject) : Asmr100FeedPlan

    /** Full-featured `POST /api/search/` supporting Kikoeru `$tag:`/`$-tag:`/`$va:`/`$circle:`/`$lang:`/`$age:`/`$rate:`/`$duration:` DSL. */
    data class SearchPost(
        val body: JsonObject,
        /** When `scope == SearchScope.AUTHOR` with an untyped name, fallback to `$circle:...$` if `$va:...$` yields zero hits. */
        val authorCircleFallbackBody: JsonObject? = null,
    ) : Asmr100FeedPlan
}

/**
 * Pure query/DSL/routing definitions for ASMR Online (`asmr-100.com` / `api.asmr-200.com`).
 * Kept free of I/O so every section, sort, scope, filter, and link route is deterministically unit-testable.
 */
internal object Asmr100FeedPlanBuilder {

    /**
     * API 排序参数映射 `(order, sort)`（均已针对 `api.asmr-200.com` 实测校验）。
     */
    fun orderSortFor(sort: FeedSort, section: String? = null): Pair<String, String> = when (sort) {
        FeedSort.POPULAR, FeedSort.VIEWS,
        FeedSort.VIEWS_TODAY, FeedSort.VIEWS_WEEK, FeedSort.VIEWS_MONTH -> "dl_count" to "desc"
        FeedSort.RATING -> "rate_average_2dp" to "desc"
        FeedSort.TRENDING -> "rate_count" to "desc"
        FeedSort.LIKES -> "review_count" to "desc"
        FeedSort.DURATION -> "duration" to "desc"
        FeedSort.OLDEST -> "release" to "asc"
        FeedSort.RANDOM -> "betterRandom" to "desc"
        FeedSort.DEFAULT -> when (section) {
            Asmr100Constants.SECTION_RECENT -> "create_date" to "desc"
            Asmr100Constants.SECTION_POPULAR -> "dl_count" to "desc"
            Asmr100Constants.SECTION_TOP_RATED -> "rate_average_2dp" to "desc"
            Asmr100Constants.SECTION_RANDOM -> "betterRandom" to "desc"
            else -> "release" to "desc"
        }
        FeedSort.NEWEST, FeedSort.RELEVANCE -> if (section == Asmr100Constants.SECTION_RECENT) {
            "create_date" to "desc"
        } else {
            "release" to "desc"
        }
    }

    fun resolveEffectiveSort(request: FeedRequest): FeedSort {
        if (request.sort != FeedSort.DEFAULT) return request.sort
        return when (request.section) {
            Asmr100Constants.SECTION_POPULAR -> FeedSort.POPULAR
            Asmr100Constants.SECTION_TOP_RATED -> FeedSort.RATING
            Asmr100Constants.SECTION_RANDOM -> FeedSort.RANDOM
            Asmr100Constants.SECTION_RECOMMENDER, Asmr100Constants.SECTION_RECOMMEND -> FeedSort.TRENDING
            Asmr100Constants.SECTION_ALL_AGES,
            Asmr100Constants.SECTION_R15,
            Asmr100Constants.SECTION_BINAURAL,
            Asmr100Constants.SECTION_EAR_CLEANING,
            Asmr100Constants.SECTION_WHISPER -> FeedSort.POPULAR
            else -> FeedSort.DEFAULT
        }
    }

    fun resolveFeedUrl(
        request: FeedRequest,
        apiBase: String = Asmr100Constants.API_BASE,
        randomSeed: Int = 42,
    ): String {
        val page = request.page.coerceAtLeast(1)
        val effectiveSort = resolveEffectiveSort(request)
        val (order, sort) = orderSortFor(effectiveSort, request.section)
        val subtitleOnly = isSubtitleRequested(request)
        return buildString {
            append(apiBase)
            append("/api/works?order=")
            append(order)
            append("&sort=")
            append(sort)
            append("&page=")
            append(page)
            append("&pageSize=")
            append(Asmr100Constants.PAGE_SIZE)
            if (subtitleOnly) {
                append("&subtitle=1")
            }
            if (order == "betterRandom") {
                append("&seed=")
                append(randomSeed.coerceIn(1, 999_999))
            }
        }
    }

    fun buildFeedPlan(
        request: FeedRequest,
        apiBase: String = Asmr100Constants.API_BASE,
        randomSeed: Int = 42,
        recommenderUuidProvider: () -> String = { "" },
    ): Asmr100FeedPlan {
        val native = nativeFeedPlan(request, apiBase, randomSeed)
        if (native is Asmr100FeedPlan.RecommendForUserPost) {
            val fields = native.body + ("recommenderUuid" to JsonPrimitive(recommenderUuidProvider()))
            return native.copy(body = JsonObject(fields))
        }
        return native ?: kotlinFeedPlan(request, apiBase, randomSeed, recommenderUuidProvider)
    }

    internal fun nativeFeedPlan(request: FeedRequest, apiBase: String, randomSeed: Int): Asmr100FeedPlan? =
        RustParsers.request(32, {
            val filters = request.advancedFilters
            text(request.section.orEmpty())
            text(effectiveCategory(request).orEmpty())
            text(request.sort.name)
            int(request.page)
            int(Asmr100Constants.PAGE_SIZE)
            int(randomSeed)
            text(request.query.orEmpty())
            text(request.scope.name)
            val language = filters.siteLanguages[Asmr100Constants.SITE_ID]?.takeUnless { it == ComicLanguage.ALL }
            text((language ?: request.language).name)
            strings(filters.includeTags)
            strings(filters.excludeTags)
            text(filters.brand.orEmpty())
            int(filters.minDurationMinutes ?: 0)
            int(filters.maxDurationMinutes ?: 0)
            int(filters.minRating ?: 0)
        }) {
            fun body() = requireNotNull(Json.parseToJsonElement(text()) as? JsonObject)
            when (int()) {
                0 -> Asmr100FeedPlan.Empty
                1 -> Asmr100FeedPlan.WorksGet(apiBase + text().also { require(it.startsWith("/api/works?")) })
                2 -> Asmr100FeedPlan.PopularPost(body())
                3 -> Asmr100FeedPlan.RecommendForUserPost(body())
                4 -> Asmr100FeedPlan.SearchPost(body(), if (hasRemaining()) body() else null)
                else -> null
            }
        }

    internal fun kotlinFeedPlan(
        request: FeedRequest,
        apiBase: String,
        randomSeed: Int,
        recommenderUuidProvider: () -> String,
    ): Asmr100FeedPlan {
        val page = request.page.coerceAtLeast(1)
        val subtitleOnly = isSubtitleRequested(request)
        val rawQuery = request.query?.trim().orEmpty()
        val isRecommendation = request.section == Asmr100Constants.SECTION_RECOMMENDER ||
            request.section == Asmr100Constants.SECTION_RECOMMEND
        val extraTokens = Asmr100FilterTokens.buildFilterTokens(request, allowTagExclusions = !isRecommendation)
        val (primaryQueryToken, fallbackCircleToken) =
            Asmr100FilterTokens.buildScopeTokens(rawQuery, request.scope)
        if (rawQuery.isNotEmpty() && primaryQueryToken == null) {
            return Asmr100FeedPlan.Empty
        }

        // Official `/api/recommender/popular` (热门作品) and `/api/recommender/recommend-for-user` (推荐作品)
        // both natively accept Kikoeru DSL tokens in `keyword` and `subtitle=1`.
        if (isRecommendation) {
            val combinedTokens = buildList {
                if (!primaryQueryToken.isNullOrBlank()) add(primaryQueryToken)
                addAll(extraTokens)
            }
            val combinedKeyword = combinedTokens.joinToString(" ").ifBlank { " " }
            return if (request.section == Asmr100Constants.SECTION_RECOMMENDER) {
                Asmr100FeedPlan.PopularPost(
                    body = Asmr100SearchBody.popularRequestBody(
                        page = page,
                        keyword = combinedKeyword,
                        subtitleOnly = subtitleOnly,
                    ),
                )
            } else {
                Asmr100FeedPlan.RecommendForUserPost(
                    body = Asmr100SearchBody.recommendForUserRequestBody(
                        recommenderUuid = recommenderUuidProvider(),
                        page = page,
                        keyword = combinedKeyword,
                        subtitleOnly = subtitleOnly,
                    ),
                )
            }
        }

        // Plain catalog listing with no search query and no DSL filter tokens uses cacheable GET /api/works.
        if (rawQuery.isEmpty() && extraTokens.isEmpty()) {
            return Asmr100FeedPlan.WorksGet(
                url = resolveFeedUrl(request = request, apiBase = apiBase, randomSeed = randomSeed),
            )
        }

        val effectiveSort = resolveEffectiveSort(request)
        val (order, sort) = orderSortFor(effectiveSort, request.section)
        val primaryTokens = buildList {
            if (!primaryQueryToken.isNullOrBlank()) add(primaryQueryToken)
            addAll(extraTokens)
        }
        val primaryKeyword = primaryTokens.joinToString(" ").ifBlank { " " }
        val primaryBody = Asmr100SearchBody.searchRequestBody(
            keyword = primaryKeyword,
            page = page,
            order = order,
            sort = sort,
            subtitleOnly = subtitleOnly,
            randomSeed = if (order == "betterRandom") randomSeed else null,
        )

        val fallbackBody = fallbackCircleToken?.let { circleToken ->
            val fallbackTokens = buildList {
                add(circleToken)
                addAll(extraTokens)
            }
            Asmr100SearchBody.searchRequestBody(
                keyword = fallbackTokens.joinToString(" "),
                page = page,
                order = order,
                sort = sort,
                subtitleOnly = subtitleOnly,
                randomSeed = if (order == "betterRandom") randomSeed else null,
            )
        }

        return Asmr100FeedPlan.SearchPost(
            body = primaryBody,
            authorCircleFallbackBody = fallbackBody,
        )
    }

    fun isSubtitleRequested(request: FeedRequest): Boolean {
        val category = effectiveCategory(request)
        return category == Asmr100Constants.SECTION_SUBTITLED ||
            request.section == Asmr100Constants.SECTION_SUBTITLED
    }

    fun effectiveCategory(request: FeedRequest): String? =
        request.advancedFilters.category?.trim()?.takeIf { it.isNotEmpty() }
            ?: request.category?.trim()?.takeIf { it.isNotEmpty() }
            ?: request.section?.trim()?.takeIf { it in Asmr100Constants.CATEGORY_SECTIONS }
}
