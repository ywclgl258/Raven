package com.raven.app.sites.audio

import com.raven.app.core.model.AdvancedFilterField
import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.sitespi.HtmlUrlCleaner
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal sealed interface Asmr100FeedPlan {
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
internal object Asmr100QueryBuilder {
    val SITE_ID: SiteId = SiteId.ASMR100
    const val BASE_URL: String = "https://www.asmr-100.com"
    const val API_BASE: String = "https://api.asmr-200.com"

    /** API 节点顺序即故障切换顺序（与官网前端内置节点列表一致）。 */
    val API_BASE_CANDIDATES: List<String> = listOf(
        "https://api.asmr-200.com",
        "https://api.asmr-300.com",
        "https://api.asmr.one",
    )

    val MIRROR_WEB_HOSTS: List<String> = listOf(
        "asmr-100.com",
        "www.asmr-200.com",
        "asmr-200.com",
        "www.asmr-300.com",
        "asmr-300.com",
        "www.asmr.one",
        "asmr.one",
    )

    /** 列表每页数量；与官网默认 24 一致。 */
    const val PAGE_SIZE: Int = 24
    const val DIRECTORY_PAGE_SIZE: Int = 50
    const val RELATED_PAGE_SIZE: Int = 10

    const val SECTION_LATEST: String = "latest"
    const val SECTION_RECENT: String = "recent"
    const val SECTION_POPULAR: String = "popular"
    const val SECTION_RECOMMENDER: String = "recommender"
    const val SECTION_RECOMMEND: String = "recommend"
    const val SECTION_SUBTITLED: String = "subtitled"
    const val SECTION_CHINESE: String = "chinese"
    const val SECTION_TOP_RATED: String = "top-rated"
    const val SECTION_ALL_AGES: String = "all-ages"
    const val SECTION_R15: String = "r15"
    const val SECTION_R18: String = "r18"
    const val SECTION_BINAURAL: String = "binaural"
    const val SECTION_EAR_CLEANING: String = "ear-cleaning"
    const val SECTION_WHISPER: String = "whisper"
    const val SECTION_RANDOM: String = "random"

    const val DIR_TAGS: String = "tags"
    const val DIR_VAS: String = "vas"
    const val DIR_CIRCLES: String = "circles"

    const val VA_PREFIX: String = "va:"
    const val CIRCLE_PREFIX: String = "circle:"

    val SUPPORTED_FEED_SORTS: List<FeedSort> = listOf(
        FeedSort.NEWEST,
        FeedSort.POPULAR,
        FeedSort.RATING,
        FeedSort.TRENDING,
        FeedSort.LIKES,
        FeedSort.DURATION,
        FeedSort.OLDEST,
        FeedSort.RANDOM,
    )

    val SUPPORTED_SEARCH_SORTS: List<FeedSort> = listOf(
        FeedSort.NEWEST,
        FeedSort.POPULAR,
        FeedSort.RATING,
        FeedSort.TRENDING,
        FeedSort.LIKES,
        FeedSort.DURATION,
        FeedSort.OLDEST,
    )

    val SUPPORTED_FILTERS: Set<AdvancedFilterField> = setOf(
        AdvancedFilterField.INCLUDE_TAGS,
        AdvancedFilterField.EXCLUDE_TAGS,
        AdvancedFilterField.CATEGORY,
        AdvancedFilterField.BRAND,
        AdvancedFilterField.DURATION,
        AdvancedFilterField.RATING,
        AdvancedFilterField.LANGUAGE,
    )

    val SECTIONS: List<SiteSectionSpec> = listOf(
        SiteSectionSpec(SECTION_LATEST, "最新发售", subtitle = "按发售日期倒序", defaultSort = FeedSort.NEWEST),
        SiteSectionSpec(SECTION_RECENT, "最近收录", subtitle = "按站内收录时间", defaultSort = FeedSort.NEWEST),
        SiteSectionSpec(SECTION_RECOMMENDER, "热门作品", subtitle = "全站近期热门音声", defaultSort = FeedSort.TRENDING),
        SiteSectionSpec(SECTION_RECOMMEND, "推荐作品", subtitle = "个性化推荐音声", defaultSort = FeedSort.TRENDING),
        SiteSectionSpec(SECTION_POPULAR, "销量排行", subtitle = "按 DLsite 销量排序", defaultSort = FeedSort.POPULAR),
        SiteSectionSpec(SECTION_SUBTITLED, "带字幕音声", subtitle = "含 LRC / VTT 字幕", category = SECTION_SUBTITLED, defaultSort = FeedSort.NEWEST),
        SiteSectionSpec(SECTION_CHINESE, "中文音声", subtitle = "简/繁中文作品", category = SECTION_CHINESE, defaultSort = FeedSort.NEWEST),
        SiteSectionSpec(SECTION_TOP_RATED, "高分精选", subtitle = "按综合评分排序", defaultSort = FeedSort.RATING),
        SiteSectionSpec(SECTION_ALL_AGES, "全年龄治愈", subtitle = "全年龄向音声", category = SECTION_ALL_AGES, defaultSort = FeedSort.POPULAR),
        SiteSectionSpec(SECTION_R15, "R15 音声", subtitle = "轻度成人向", category = SECTION_R15, defaultSort = FeedSort.POPULAR),
        SiteSectionSpec(SECTION_R18, "R18 音声", subtitle = "成人向同人音声", category = SECTION_R18, defaultSort = FeedSort.NEWEST),
        SiteSectionSpec(SECTION_BINAURAL, "环绕音 / 人头麦", subtitle = "双声道立体声录制", category = SECTION_BINAURAL, defaultSort = FeedSort.POPULAR),
        SiteSectionSpec(SECTION_EAR_CLEANING, "掏耳 / 耳搔", subtitle = "经典掏耳助眠", category = SECTION_EAR_CLEANING, defaultSort = FeedSort.POPULAR),
        SiteSectionSpec(SECTION_WHISPER, "耳语 / 哄睡", subtitle = "轻声细语陪伴", category = SECTION_WHISPER, defaultSort = FeedSort.POPULAR),
        SiteSectionSpec(SECTION_RANDOM, "手气不错", subtitle = "随机发现音声", defaultSort = FeedSort.RANDOM),
        SiteSectionSpec(DIR_TAGS, "标签目录", subtitle = "按作品数浏览全部标签", isDirectory = true),
        SiteSectionSpec(DIR_VAS, "声优 / CV 目录", subtitle = "按作品数浏览声优", isDirectory = true),
        SiteSectionSpec(DIR_CIRCLES, "社团目录", subtitle = "按作品数浏览社团", isDirectory = true),
    )

    val DESCRIPTOR: SiteDescriptor = SiteDescriptor(
        id = SITE_ID,
        displayName = "ASMR Online",
        shortName = "ASMR100",
        primaryKind = MediaKind.AUDIO,
        supportedKinds = setOf(MediaKind.AUDIO),
        defaultHost = "www.asmr-100.com",
        mirrorHosts = MIRROR_WEB_HOSTS,
        capabilities = setOf(
            SiteCapability.FEED,
            SiteCapability.EXPLORE,
            SiteCapability.SEARCH,
            SiteCapability.ADVANCED_SEARCH,
            SiteCapability.DIRECTORY,
            SiteCapability.TAGS,
            SiteCapability.AUTHORS,
            SiteCapability.RELATED,
            SiteCapability.AUTH,
            SiteCapability.MIRRORS,
            SiteCapability.LANGUAGE_FILTER,
            SiteCapability.LISTING_TAGS,
            SiteCapability.SERVER_EXCLUDE_TAGS,
        ),
        accessNote = "数据来自 ASMR Online 公开 API，支持热门作品、推荐作品、带字幕/语言/声优/社团/标签检索与直连播放；可选登录同步个性化推荐",
        feedSorts = SUPPORTED_FEED_SORTS,
        sections = SECTIONS,
        searchScopes = listOf(SearchScope.ALL, SearchScope.TAG, SearchScope.AUTHOR),
        supportedFilters = SUPPORTED_FILTERS,
        networkProfile = SiteNetworkProfile(
            userAgent = SiteNetworkProfile.DEFAULT_MOBILE_UA,
            referer = "$BASE_URL/",
            apiBase = API_BASE,
            apiHosts = setOf(
                "api.asmr-200.com",
                "api.asmr-300.com",
                "api.asmr-100.com",
                "api.asmr.one",
            ),
            mediaDomains = setOf("kiko-play-niptan.one"),
        ),
    )

    /**
     * API 排序参数映射 `(order, sort)`（均已针对 `api.asmr-200.com` 实测校验）。
     */
    fun orderSortFor(sort: FeedSort, section: String? = null): Pair<String, String> = when (sort) {
        FeedSort.POPULAR, FeedSort.VIEWS -> "dl_count" to "desc"
        FeedSort.RATING -> "rate_average_2dp" to "desc"
        FeedSort.TRENDING -> "rate_count" to "desc"
        FeedSort.LIKES -> "review_count" to "desc"
        FeedSort.DURATION -> "duration" to "desc"
        FeedSort.OLDEST -> "release" to "asc"
        FeedSort.RANDOM -> "betterRandom" to "desc"
        FeedSort.DEFAULT -> when (section) {
            SECTION_RECENT -> "create_date" to "desc"
            SECTION_POPULAR -> "dl_count" to "desc"
            SECTION_TOP_RATED -> "rate_average_2dp" to "desc"
            SECTION_RANDOM -> "betterRandom" to "desc"
            else -> "release" to "desc"
        }
        FeedSort.NEWEST, FeedSort.RELEVANCE -> if (section == SECTION_RECENT) {
            "create_date" to "desc"
        } else {
            "release" to "desc"
        }
    }

    fun resolveEffectiveSort(request: FeedRequest): FeedSort {
        if (request.sort != FeedSort.DEFAULT) return request.sort
        return when (request.section) {
            SECTION_POPULAR -> FeedSort.POPULAR
            SECTION_TOP_RATED -> FeedSort.RATING
            SECTION_RANDOM -> FeedSort.RANDOM
            SECTION_RECOMMENDER, SECTION_RECOMMEND -> FeedSort.TRENDING
            SECTION_ALL_AGES, SECTION_R15, SECTION_BINAURAL, SECTION_EAR_CLEANING, SECTION_WHISPER -> FeedSort.POPULAR
            else -> FeedSort.DEFAULT
        }
    }

    fun resolveFeedUrl(
        request: FeedRequest,
        apiBase: String = API_BASE,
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
            append(PAGE_SIZE)
            if (subtitleOnly) {
                append("&subtitle=1")
            }
            if (order == "betterRandom") {
                append("&seed=")
                append(randomSeed.coerceIn(1, 999_999))
            }
        }
    }

    fun searchRequestBody(
        keyword: String,
        page: Int,
        order: String,
        sort: String,
        subtitleOnly: Boolean = false,
        pageSize: Int = PAGE_SIZE,
        randomSeed: Int? = null,
    ): JsonObject = buildJsonObject {
        put("keyword", keyword)
        put("order", order)
        put("sort", sort)
        put("page", page.coerceAtLeast(1))
        put("pageSize", pageSize.coerceIn(1, 100))
        if (subtitleOnly) {
            put("subtitle", 1)
        } else {
            put("subtitle", JsonNull)
        }
        put("localSubtitledWorks", JsonArray(emptyList()))
        put("includeTranslationWorks", true)
        put("withPlaylistStatus", false)
        if (order == "betterRandom" && randomSeed != null) {
            put("seed", randomSeed.coerceIn(1, 999_999))
        }
    }

    fun popularRequestBody(
        page: Int,
        keyword: String = " ",
        subtitleOnly: Boolean = false,
        pageSize: Int = PAGE_SIZE,
    ): JsonObject = buildJsonObject {
        put("keyword", keyword.ifBlank { " " })
        put("page", page.coerceAtLeast(1))
        put("pageSize", pageSize.coerceIn(1, 100))
        put("subtitle", if (subtitleOnly) 1 else 0)
        put("localSubtitledWorks", JsonArray(emptyList()))
        put("withPlaylistStatus", JsonArray(emptyList()))
    }

    fun recommendForUserRequestBody(
        recommenderUuid: String,
        page: Int,
        keyword: String = " ",
        subtitleOnly: Boolean = false,
        pageSize: Int = PAGE_SIZE,
    ): JsonObject = buildJsonObject {
        put("keyword", keyword.ifBlank { " " })
        put("recommenderUuid", recommenderUuid)
        put("page", page.coerceAtLeast(1))
        put("pageSize", pageSize.coerceIn(1, 100))
        put("subtitle", if (subtitleOnly) 1 else 0)
        put("localSubtitledWorks", JsonArray(emptyList()))
        put("withPlaylistStatus", JsonArray(emptyList()))
    }

    fun buildFeedPlan(
        request: FeedRequest,
        apiBase: String = API_BASE,
        randomSeed: Int = 42,
        recommenderUuidProvider: () -> String = { "" },
    ): Asmr100FeedPlan {
        val page = request.page.coerceAtLeast(1)
        val subtitleOnly = isSubtitleRequested(request)
        val rawQuery = request.query?.trim().orEmpty()
        val isRecommendation = request.section == SECTION_RECOMMENDER || request.section == SECTION_RECOMMEND
        val extraTokens = buildFilterTokens(request, allowTagExclusions = !isRecommendation)

        // Official `/api/recommender/popular` (热门作品) and `/api/recommender/recommend-for-user` (推荐作品)
        // both natively accept Kikoeru DSL tokens in `keyword` and `subtitle=1`.
        if (isRecommendation) {
            val (primaryQueryToken, _) = buildScopeTokens(rawQuery, request.scope)
            val combinedTokens = buildList {
                if (!primaryQueryToken.isNullOrBlank()) add(primaryQueryToken)
                addAll(extraTokens)
            }
            val combinedKeyword = combinedTokens.joinToString(" ").ifBlank { " " }
            return if (request.section == SECTION_RECOMMENDER) {
                Asmr100FeedPlan.PopularPost(
                    body = popularRequestBody(
                        page = page,
                        keyword = combinedKeyword,
                        subtitleOnly = subtitleOnly,
                    ),
                )
            } else {
                Asmr100FeedPlan.RecommendForUserPost(
                    body = recommendForUserRequestBody(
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
        val (primaryQueryToken, fallbackCircleToken) = buildScopeTokens(rawQuery, request.scope)
        val primaryTokens = buildList {
            if (!primaryQueryToken.isNullOrBlank()) add(primaryQueryToken)
            addAll(extraTokens)
        }
        val primaryKeyword = primaryTokens.joinToString(" ").ifBlank { " " }
        val primaryBody = searchRequestBody(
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
            searchRequestBody(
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
        return category == SECTION_SUBTITLED || request.section == SECTION_SUBTITLED
    }

    fun effectiveCategory(request: FeedRequest): String? =
        request.advancedFilters.category?.trim()?.takeIf { it.isNotEmpty() }
            ?: request.category?.trim()?.takeIf { it.isNotEmpty() }
            ?: request.section?.trim()?.takeIf { it in CATEGORY_SECTIONS }

    private fun buildFilterTokens(request: FeedRequest, allowTagExclusions: Boolean): List<String> {
        val filters: AdvancedSearchFilters = request.advancedFilters
        val tokens = ArrayList<String>()

        when (effectiveCategory(request)) {
            SECTION_CHINESE -> tokens.add("\$lang:CHI\$")
            SECTION_ALL_AGES -> tokens.add("\$age:general\$")
            SECTION_R15 -> tokens.add("\$age:r15\$")
            SECTION_R18 -> tokens.add("\$age:adult\$")
            SECTION_BINAURAL -> tokens.add("\$tag:バイノーラル/ダミヘ\$")
            SECTION_EAR_CLEANING -> tokens.add("\$tag:耳かき\$")
            SECTION_WHISPER -> tokens.add("\$tag:ささやき\$")
        }

        val effectiveLang = filters.siteLanguages[SITE_ID]?.takeIf { it != ComicLanguage.ALL }
            ?: request.language
        when (effectiveLang) {
            ComicLanguage.CHINESE -> if ("\$lang:CHI\$" !in tokens) tokens.add("\$lang:CHI\$")
            ComicLanguage.JAPANESE -> tokens.add("\$lang:JPN\$")
            ComicLanguage.CHINESE_AND_JAPANESE -> tokens.add("\$-lang:ENG\$")
            ComicLanguage.ALL -> Unit
        }

        filters.includeTags.forEach { rawTag ->
            sanitizeDslValue(rawTag)?.let { clean ->
                tokens.add("\$tag:$clean\$")
            }
        }
        if (allowTagExclusions) {
            filters.excludeTags.forEach { rawTag ->
                sanitizeDslValue(rawTag.trim().removePrefix("-"))?.let { clean ->
                    tokens.add("\$-tag:$clean\$")
                }
            }
        }
        filters.brand?.let(::sanitizeDslValue)?.let { circle ->
            tokens.add("\$circle:$circle\$")
        }
        filters.minDurationMinutes?.takeIf { it > 0 }?.let { mins ->
            tokens.add("\$duration:${mins}m\$")
        }
        filters.maxDurationMinutes?.takeIf { it > 0 }?.let { mins ->
            tokens.add("\$-duration:${mins}m\$")
        }
        filters.minRating?.takeIf { it in 1..5 }?.let { rating ->
            tokens.add("\$rate:$rating\$")
        }

        return tokens.distinct()
    }

    /**
     * Converts a user query + [SearchScope] into `(primaryToken, optionalCircleFallbackToken)`.
     */
    fun buildScopeTokens(rawQuery: String, scope: SearchScope): Pair<String?, String?> {
        val trimmed = rawQuery.trim()
        if (trimmed.isEmpty()) return null to null
        return when (scope) {
            SearchScope.ALL -> trimmed to null
            SearchScope.TAG -> {
                if (trimmed.startsWith("\$tag:") && trimmed.endsWith("\$")) {
                    trimmed to null
                } else {
                    sanitizeDslValue(trimmed)?.let { "\$tag:$it\$" } to null
                }
            }
            SearchScope.AUTHOR -> when {
                trimmed.startsWith("\$va:", ignoreCase = true) && trimmed.endsWith("\$") ->
                    trimmed to null
                trimmed.startsWith("\$circle:", ignoreCase = true) && trimmed.endsWith("\$") ->
                    trimmed to null
                trimmed.startsWith(VA_PREFIX, ignoreCase = true) ->
                    sanitizeDslValue(trimmed.substring(VA_PREFIX.length))?.let { "\$va:$it\$" } to null
                trimmed.startsWith(CIRCLE_PREFIX, ignoreCase = true) ->
                    sanitizeDslValue(trimmed.substring(CIRCLE_PREFIX.length))?.let { "\$circle:$it\$" } to null
                else -> {
                    val clean = sanitizeDslValue(trimmed)
                    if (clean == null) null to null else "\$va:$clean\$" to "\$circle:$clean\$"
                }
            }
            SearchScope.CHARACTER -> trimmed to null
        }
    }

    fun sanitizeDslValue(raw: String): String? {
        val cleaned = HtmlUrlCleaner.cleanText(raw)
            .replace("$", "")
            .trim()
        return cleaned.takeIf { it.isNotEmpty() }
    }

    fun feedTitle(request: FeedRequest): String {
        val rawQuery = request.query?.trim().orEmpty()
        if (rawQuery.isNotEmpty()) {
            return when {
                rawQuery.startsWith(VA_PREFIX, ignoreCase = true) ->
                    "CV：${rawQuery.substring(VA_PREFIX.length)}"
                rawQuery.startsWith(CIRCLE_PREFIX, ignoreCase = true) ->
                    "社团：${rawQuery.substring(CIRCLE_PREFIX.length)}"
                rawQuery.startsWith("\$va:", ignoreCase = true) && rawQuery.endsWith("\$") ->
                    "CV：${rawQuery.substring(4, rawQuery.length - 1)}"
                rawQuery.startsWith("\$circle:", ignoreCase = true) && rawQuery.endsWith("\$") ->
                    "社团：${rawQuery.substring(8, rawQuery.length - 1)}"
                rawQuery.startsWith("\$tag:", ignoreCase = true) && rawQuery.endsWith("\$") ->
                    rawQuery.substring(5, rawQuery.length - 1)
                else -> rawQuery
            }
        }
        val sectionId = if (request.section == SECTION_RECOMMENDER || request.section == SECTION_RECOMMEND) {
            request.section
        } else {
            effectiveCategory(request) ?: request.section
        }
        SECTIONS.firstOrNull { !it.isDirectory && (it.id == sectionId || it.category == sectionId) }?.let {
            return it.title
        }
        return when (request.sort) {
            FeedSort.POPULAR, FeedSort.VIEWS -> "人气音声"
            FeedSort.RATING -> "高分精选"
            FeedSort.TRENDING -> "热门评价"
            FeedSort.LIKES -> "热议音声"
            FeedSort.DURATION -> "超长音声"
            FeedSort.RANDOM -> "手气不错"
            FeedSort.OLDEST -> "早期音声"
            else -> "最新音声"
        }
    }

    fun directoryWorkUrl(token: String): String =
        "$BASE_URL/works?keyword=${HtmlUrlCleaner.encodeQueryParam(token)}"

    private val CATEGORY_SECTIONS: Set<String> = setOf(
        SECTION_SUBTITLED,
        SECTION_CHINESE,
        SECTION_ALL_AGES,
        SECTION_R15,
        SECTION_R18,
        SECTION_BINAURAL,
        SECTION_EAR_CLEANING,
        SECTION_WHISPER,
    )
}
