package com.raven.app.sites.audio

import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.SiteException
import com.raven.app.core.sitespi.suspendRunCatching
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.util.Locale
import com.raven.app.core.sitespi.safeInt
import com.raven.app.core.sitespi.safeLong
import com.raven.app.core.sitespi.safeArray
import com.raven.app.core.sitespi.safeObject

// ---- feed execution ----

internal suspend fun Asmr100SitePlugin.executeFeed(
    request: FeedRequest,
    allowTagExclusions: Boolean = false,
): FeedPage {
    val filters = request.advancedFilters
    val feedRequest = if (!allowTagExclusions && filters.excludeTags.isNotEmpty()) {
        request.copy(advancedFilters = filters.copy(excludeTags = emptyList()))
    } else {
        request
    }
    val page = feedRequest.page.coerceAtLeast(1)
    val randomSeed = this.resolveRandomSeed(feedRequest, page)
    val plan = Asmr100QueryBuilder.buildFeedPlan(
        request = feedRequest,
        apiBase = Asmr100SitePlugin.API_BASE,
        randomSeed = randomSeed ?: 42,
        recommenderUuidProvider = asmrAuthProvider::resolveRecommenderUuid,
    )
    val root = when (plan) {
        is Asmr100FeedPlan.Empty -> return FeedPage(
            items = emptyList(),
            nextPage = null,
            hasMore = false,
            totalCount = 0,
            title = Asmr100SitePlugin.feedTitle(feedRequest),
            fromCache = false,
        )
        is Asmr100FeedPlan.WorksGet -> parseJsonObject(this.getApiJson(plan.url))
        is Asmr100FeedPlan.PopularPost -> parseJsonObject(
            this.postApiJson(
                path = "/api/recommender/popular",
                body = plan.body.toString(),
                allowCache = true,
            ),
        )
        is Asmr100FeedPlan.RecommendForUserPost -> parseJsonObject(
            this.postApiJson(
                path = "/api/recommender/recommend-for-user",
                body = plan.body.toString(),
                allowCache = false,
            ),
        )
        is Asmr100FeedPlan.SearchPost -> this.executeSearchPlan(feedRequest, page, plan)
    }
    return this.parseFeedResponse(
        root = root,
        request = feedRequest,
        page = page,
        randomSeed = randomSeed,
        isUnfilteredCatalog = plan is Asmr100FeedPlan.WorksGet && feedRequest.query.isNullOrBlank(),
    )
}

internal suspend fun Asmr100SitePlugin.executeSearchPlan(
    request: FeedRequest,
    page: Int,
    plan: Asmr100FeedPlan.SearchPost,
): JsonObject {
    val fallbackBody = plan.authorCircleFallbackBody
    val cacheKey = request.copy(
        page = 1,
        cursor = null,
        query = request.query?.trim()?.lowercase(Locale.ROOT),
    )
    if (fallbackBody != null && page > 1) {
        if (authorCircleFallbackCache.get(cacheKey) == true) {
            return parseJsonObject(this.postApiJson("/api/search/", fallbackBody.toString(), allowCache = false))
        }
        val primaryRoot = parseJsonObject(this.postApiJson("/api/search/", plan.body.toString(), allowCache = false))
        if (!isEmptySearchRoot(primaryRoot)) {
            authorCircleFallbackCache.put(cacheKey, false)
            return primaryRoot
        }
        // Cache miss (expired/evicted/direct page jump): probe page 1 of `$va:` before assuming circle.
        val probeBody = JsonObject(plan.body + ("page" to JsonPrimitive(1)))
        val probeRoot = suspendRunCatching {
            parseJsonObject(this.postApiJson("/api/search/", probeBody.toString(), allowCache = false))
        }.getOrNull()
        if (probeRoot == null || !isEmptySearchRoot(probeRoot)) return primaryRoot
        val fallbackRoot = suspendRunCatching {
            parseJsonObject(this.postApiJson("/api/search/", fallbackBody.toString(), allowCache = false))
        }.getOrNull()
        if (fallbackRoot != null && !isEmptySearchRoot(fallbackRoot)) {
            authorCircleFallbackCache.put(cacheKey, true)
            return fallbackRoot
        }
        return primaryRoot
    }
    val primaryRoot = parseJsonObject(this.postApiJson("/api/search/", plan.body.toString(), allowCache = false))
    if (fallbackBody == null || page != 1) return primaryRoot

    if (isEmptySearchRoot(primaryRoot)) {
        val fallbackRoot = suspendRunCatching {
            parseJsonObject(this.postApiJson("/api/search/", fallbackBody.toString(), allowCache = false))
        }.getOrNull()
        if (fallbackRoot != null && !isEmptySearchRoot(fallbackRoot)) {
            authorCircleFallbackCache.put(cacheKey, true)
            return fallbackRoot
        }
    } else {
        authorCircleFallbackCache.put(cacheKey, false)
    }
    return primaryRoot
}

private fun isEmptySearchRoot(root: JsonObject): Boolean {
    val works = root.safeArray("works") ?: return false
    val count = root.safeObject("pagination")?.safeLong("totalCount") ?: 0L
    return works.isEmpty() && count == 0L
}

internal fun Asmr100SitePlugin.parseFeedResponse(
    root: JsonObject,
    request: FeedRequest,
    page: Int,
    randomSeed: Int?,
    isUnfilteredCatalog: Boolean,
    personal: Boolean = false,
): FeedPage {
    val works = root.safeArray("works")
        ?: throw SiteException.ParseError("音声列表缺少 works 数组，API 可能已改版", siteId = Asmr100SitePlugin.SITE_ID)
    val rawItems = works.mapNotNull { node -> node as? JsonObject }
        .mapNotNull { node ->
            val item = Asmr100Parsers.workItemFromJson(node)
            if (item != null) {
                node.safeInt("id")?.let { numericId ->
                    workNumericIdCache.put(item.id.uppercase(Locale.ROOT), numericId)
                }
            }
            item
        }
        .distinctBy { it.id }
    val items = Asmr100Parsers.applyLocalFilters(rawItems, request.advancedFilters)
    val pagination = root.safeObject("pagination")
    val totalCount = pagination?.safeLong("totalCount") ?: 0L
    val pageSize = pagination?.safeInt("pageSize")?.takeIf { it > 0 } ?: Asmr100SitePlugin.PAGE_SIZE
    if (personal) root.hasNextAccountPage(page, rawItems.size)
    if (personal && rawItems.isEmpty() && works.isNotEmpty()) {
        throw SiteException.ParseError("听单内容格式异常", id)
    }
    val totalPages = ceilDiv(totalCount.toInt(), pageSize).coerceAtLeast(page)
    if (rawItems.isEmpty() && isUnfilteredCatalog && totalCount == 0L) {
        throw SiteException.ParseError("音声列表为空且无分页信息，API 可能已改版", siteId = Asmr100SitePlugin.SITE_ID)
    }
    val hasMore = page < totalPages
    return FeedPage(
        items = items,
        nextPage = if (hasMore) page + 1 else null,
        nextCursor = if (hasMore && randomSeed != null) "$randomSeed:${page + 1}" else null,
        hasMore = hasMore,
        totalPages = totalPages,
        totalCount = totalCount.toInt().takeIf { it > 0 },
        title = if (personal) null else Asmr100SitePlugin.feedTitle(request),
        fromCache = false,
    )
}

internal fun JsonObject.hasNextAccountPage(page: Int, returned: Int): Boolean {
    fun invalid(): Nothing = throw SiteException.ParseError("原站听单或分页数据不完整，请重试", Asmr100SitePlugin.SITE_ID)
    val pagination = safeObject("pagination") ?: invalid()
    val count = pagination.safeInt("totalCount")?.takeIf { it >= returned } ?: invalid()
    val size = pagination.safeInt("pageSize")?.takeIf { it > 0 } ?: invalid()
    if (pagination.safeInt("currentPage") != page || (returned == 0 && count > 0)) invalid()
    return page.toLong() * size < count
}

internal fun Asmr100SitePlugin.resolveRandomSeed(request: FeedRequest, page: Int): Int? {
    if (Asmr100QueryBuilder.resolveEffectiveSort(request) != FeedSort.RANDOM) return null
    if (page == 1) return randomSeedProvider().coerceIn(1, 999_999)
    // Older saved requests and direct jumps may lack a cursor. Give those pages a stable ordering.
    val cursor = request.cursor ?: return 42
    return cursor.substringBefore(':').toIntOrNull()?.takeIf { it in 1..999_999 } ?: 42
}

private fun ceilDiv(value: Int, divisor: Int): Int =
    if (value <= 0 || divisor <= 0) 1 else (value + divisor - 1) / divisor
