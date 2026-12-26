package com.raven.app.sites.audio

import com.raven.app.core.common.RustParsers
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
    val unfiltered = plan is Asmr100FeedPlan.WorksGet && feedRequest.query.isNullOrBlank()
    fun fromRoot(root: JsonObject) = parseFeedResponse(root, feedRequest, page, randomSeed, unfiltered)
    val json = when (plan) {
        is Asmr100FeedPlan.Empty -> return FeedPage(
            items = emptyList(), nextPage = null, hasMore = false, totalCount = 0,
            title = Asmr100SitePlugin.feedTitle(feedRequest), fromCache = false,
        )
        is Asmr100FeedPlan.WorksGet -> {
            val (text, frame) = getApiPage(plan.url, worksParser(page, feedRequest))
            return nativeWorks(text, feedRequest, page, randomSeed, unfiltered, frame = frame)
                ?: fromRoot(parseJsonObject(text))
        }
        is Asmr100FeedPlan.PopularPost -> postApiJson("/api/recommender/popular", plan.body.toString(), allowCache = true)
        is Asmr100FeedPlan.RecommendForUserPost ->
            postApiJson("/api/recommender/recommend-for-user", plan.body.toString(), allowCache = false)
        is Asmr100FeedPlan.SearchPost -> {
            if (plan.authorCircleFallbackBody != null) executeSearchPlan(feedRequest, page, plan)
            else postApiJson("/api/search/", plan.body.toString(), allowCache = false)
        }
    }
    return nativeWorks(json, feedRequest, page, randomSeed, unfiltered) ?: fromRoot(parseJsonObject(json))
}

private suspend fun Asmr100SitePlugin.executeSearchPlan(
    request: FeedRequest,
    page: Int,
    plan: Asmr100FeedPlan.SearchPost,
): String {
    val circle = requireNotNull(plan.authorCircleFallbackBody)
    val cacheKey = request.copy(page = 1, cursor = null, query = request.query?.trim()?.lowercase(Locale.ROOT))
    suspend fun fetch(body: JsonObject) = postApiJson("/api/search/", body.toString(), allowCache = false)
    if (page > 1 && authorCircleFallbackCache.get(cacheKey) == true) return fetch(circle)

    fun decide(stage: String, response: String): String {
        val root = parseJsonObject(response)
        val hasRows = root.safeArray("works")?.isEmpty() != true
        val total = root.safeObject("pagination")?.safeLong("totalCount") ?: 0L
        val decision = RustParsers.request(37, {
            int(page)
            text(stage)
            flag(hasRows)
            long(total)
        }) { text() }
        return checkNotNull(decision) { "Rust op 37 unavailable" }
    }

    val primary = fetch(plan.body)
    when (decide("primary", primary)) {
        "rememberPrimary" -> {
            authorCircleFallbackCache.put(cacheKey, false)
            return primary
        }
        "probeFirst" -> {
            val probe = JsonObject(plan.body + ("page" to JsonPrimitive(1)))
            val decision = suspendRunCatching { decide("probe", fetch(probe)) }.getOrNull()
            if (decision != "tryCircle") return primary
        }
        "tryCircle" -> Unit
        else -> return primary
    }
    val alternative = suspendRunCatching {
        fetch(circle).takeIf { decide("circle", it) == "rememberCircle" }
    }.getOrNull() ?: return primary
    authorCircleFallbackCache.put(cacheKey, true)
    return alternative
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
    if (personal && RustParsers.available) {
        val catalog = JsonObject(root.filterKeys { it == "works" || it == "pagination" })
        nativeWorks(catalog.toString(), request, page, randomSeed, false, personal = root)
            ?.let { return it }
    }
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
    val totalPages = ceilDiv(totalCount.toInt(), pageSize).coerceAtLeast(page)
    val total = totalCount.toInt().takeIf { it > 0 }
    validateWorkPage(page, rawItems.size, isUnfilteredCatalog, total, root.takeIf { personal })
    val hasMore = page < totalPages
    return FeedPage(
        items = items,
        nextPage = if (hasMore) page + 1 else null,
        nextCursor = if (hasMore && randomSeed != null) "$randomSeed:${page + 1}" else null,
        hasMore = hasMore,
        totalPages = totalPages,
        totalCount = total,
        title = if (personal) null else Asmr100SitePlugin.feedTitle(request),
        fromCache = false,
    )
}

internal fun JsonObject.hasNextAccountPage(page: Int, returned: Int): Boolean {
    fun invalid(): Nothing = throw SiteException.ParseError("原站听单或分页数据不完整，请重试", Asmr100SitePlugin.SITE_ID)
    val pagination = safeObject("pagination") ?: invalid()
    val count = pagination.safeInt("totalCount") ?: invalid()
    val size = pagination.safeInt("pageSize") ?: invalid()
    val current = pagination.safeInt("currentPage") ?: invalid()
    val result = RustParsers.request(38, {
        int(page)
        int(returned)
        int(count)
        int(size)
        int(current)
    }) { int() }
    return when (checkNotNull(result) { "Rust op 38 unavailable" }) {
        0 -> false
        1 -> true
        else -> invalid()
    }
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
