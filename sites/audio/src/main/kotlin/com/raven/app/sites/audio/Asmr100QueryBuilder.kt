package com.raven.app.sites.audio

import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import kotlinx.serialization.json.JsonObject

/**
 * Backward-compatible facade for the pure query/DSL/routing definitions of ASMR Online.
 * Implementations live in [Asmr100Constants], [Asmr100FeedPlanBuilder], [Asmr100SearchBody]
 * and [Asmr100FilterTokens].
 */
internal object Asmr100QueryBuilder {
    val SITE_ID: SiteId = Asmr100Constants.SITE_ID
    const val BASE_URL: String = Asmr100Constants.BASE_URL
    const val API_BASE: String = Asmr100Constants.API_BASE

    /** API 节点顺序即故障切换顺序（与官网前端内置节点列表一致）。 */
    val API_BASE_CANDIDATES: List<String> = Asmr100Constants.API_BASE_CANDIDATES

    val MIRROR_WEB_HOSTS: List<String> = Asmr100Constants.MIRROR_WEB_HOSTS

    /** 列表每页数量；与官网默认 24 一致。 */
    const val PAGE_SIZE: Int = Asmr100Constants.PAGE_SIZE
    const val DIRECTORY_PAGE_SIZE: Int = Asmr100Constants.DIRECTORY_PAGE_SIZE
    const val RELATED_PAGE_SIZE: Int = Asmr100Constants.RELATED_PAGE_SIZE

    const val SECTION_LATEST: String = Asmr100Constants.SECTION_LATEST
    const val SECTION_RECENT: String = Asmr100Constants.SECTION_RECENT
    const val SECTION_POPULAR: String = Asmr100Constants.SECTION_POPULAR
    const val SECTION_RECOMMENDER: String = Asmr100Constants.SECTION_RECOMMENDER
    const val SECTION_RECOMMEND: String = Asmr100Constants.SECTION_RECOMMEND
    const val SECTION_SUBTITLED: String = Asmr100Constants.SECTION_SUBTITLED
    const val SECTION_CHINESE: String = Asmr100Constants.SECTION_CHINESE
    const val SECTION_TOP_RATED: String = Asmr100Constants.SECTION_TOP_RATED
    const val SECTION_ALL_AGES: String = Asmr100Constants.SECTION_ALL_AGES
    const val SECTION_R15: String = Asmr100Constants.SECTION_R15
    const val SECTION_R18: String = Asmr100Constants.SECTION_R18
    const val SECTION_BINAURAL: String = Asmr100Constants.SECTION_BINAURAL
    const val SECTION_EAR_CLEANING: String = Asmr100Constants.SECTION_EAR_CLEANING
    const val SECTION_WHISPER: String = Asmr100Constants.SECTION_WHISPER
    const val SECTION_RANDOM: String = Asmr100Constants.SECTION_RANDOM

    const val DIR_TAGS: String = Asmr100Constants.DIR_TAGS
    const val DIR_VAS: String = Asmr100Constants.DIR_VAS
    const val DIR_CIRCLES: String = Asmr100Constants.DIR_CIRCLES

    const val VA_PREFIX: String = Asmr100Constants.VA_PREFIX
    const val CIRCLE_PREFIX: String = Asmr100Constants.CIRCLE_PREFIX

    val SUPPORTED_FEED_SORTS: List<FeedSort> = Asmr100Constants.SUPPORTED_FEED_SORTS
    val SUPPORTED_SEARCH_SORTS: List<FeedSort> = Asmr100Constants.SUPPORTED_SEARCH_SORTS
    val SUPPORTED_FILTERS: Set<com.raven.app.core.model.AdvancedFilterField> =
        Asmr100Constants.SUPPORTED_FILTERS

    val DESCRIPTOR: SiteDescriptor = Asmr100Constants.DESCRIPTOR

    fun orderSortFor(sort: FeedSort, section: String? = null): Pair<String, String> =
        Asmr100FeedPlanBuilder.orderSortFor(sort, section)

    fun resolveEffectiveSort(request: FeedRequest): FeedSort =
        Asmr100FeedPlanBuilder.resolveEffectiveSort(request)

    fun resolveFeedUrl(
        request: FeedRequest,
        apiBase: String = API_BASE,
        randomSeed: Int = 42,
    ): String = Asmr100FeedPlanBuilder.resolveFeedUrl(request, apiBase, randomSeed)

    fun searchRequestBody(
        keyword: String,
        page: Int,
        order: String,
        sort: String,
        subtitleOnly: Boolean = false,
        pageSize: Int = PAGE_SIZE,
        randomSeed: Int? = null,
    ): JsonObject = Asmr100SearchBody.searchRequestBody(
        keyword = keyword,
        page = page,
        order = order,
        sort = sort,
        subtitleOnly = subtitleOnly,
        pageSize = pageSize,
        randomSeed = randomSeed,
    )

    fun popularRequestBody(
        page: Int,
        keyword: String = " ",
        subtitleOnly: Boolean = false,
        pageSize: Int = PAGE_SIZE,
    ): JsonObject = Asmr100SearchBody.popularRequestBody(
        page = page,
        keyword = keyword,
        subtitleOnly = subtitleOnly,
        pageSize = pageSize,
    )

    fun recommendForUserRequestBody(
        recommenderUuid: String,
        page: Int,
        keyword: String = " ",
        subtitleOnly: Boolean = false,
        pageSize: Int = PAGE_SIZE,
    ): JsonObject = Asmr100SearchBody.recommendForUserRequestBody(
        recommenderUuid = recommenderUuid,
        page = page,
        keyword = keyword,
        subtitleOnly = subtitleOnly,
        pageSize = pageSize,
    )

    fun buildFeedPlan(
        request: FeedRequest,
        apiBase: String = API_BASE,
        randomSeed: Int = 42,
        recommenderUuidProvider: () -> String = { "" },
    ): Asmr100FeedPlan = Asmr100FeedPlanBuilder.buildFeedPlan(
        request = request,
        apiBase = apiBase,
        randomSeed = randomSeed,
        recommenderUuidProvider = recommenderUuidProvider,
    )

    fun isSubtitleRequested(request: FeedRequest): Boolean =
        Asmr100FeedPlanBuilder.isSubtitleRequested(request)

    fun effectiveCategory(request: FeedRequest): String? =
        Asmr100FeedPlanBuilder.effectiveCategory(request)

    fun buildScopeTokens(rawQuery: String, scope: SearchScope): Pair<String?, String?> =
        Asmr100FilterTokens.buildScopeTokens(rawQuery, scope)

    fun sanitizeDslValue(raw: String): String? =
        Asmr100FilterTokens.sanitizeDslValue(raw)

    fun feedTitle(request: FeedRequest): String =
        Asmr100FilterTokens.feedTitle(request)

    fun directoryWorkUrl(token: String): String =
        Asmr100FilterTokens.directoryWorkUrl(token)
}
