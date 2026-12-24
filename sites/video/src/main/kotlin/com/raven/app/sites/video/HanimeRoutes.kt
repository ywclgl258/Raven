package com.raven.app.sites.video

import com.raven.app.core.common.RustParsers
import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.SiteSessionStore
import org.jsoup.nodes.Document

internal object HanimeRoutes {

private val videoHrefRegex = Regex("[?&]v=(\\d+)")
private val USER_ID_REGEX = Regex("/user/(\\d+)")

internal fun videoId(url: String): String? = videoHrefRegex.find(url)?.groupValues?.get(1)

internal fun resolveFeedUrl(
    request: FeedRequest,
    baseUrl: String = HanimeSitePlugin.BASE_URL,
    accountUserId: String? = null,
): String {
    VideoSiteSupport.validateFilters(request.advancedFilters, SiteId.HANIME1)
    val page = request.page.coerceAtLeast(1)
    val section = request.section?.trim().orEmpty()
    nativeAccountUrl(baseUrl, section, accountUserId, page)?.let { return it }
    VideoFeedRoute.Hanime.url(request, baseUrl) {
        int(if (section in HanimeSitePlugin.genreKeys) 1 else 0)
        text(HanimeSitePlugin.sortKeyMap[section].orEmpty())
        text(HanimeSitePlugin.DESCRIPTOR.sections.firstOrNull { it.id == section }?.defaultSort?.name.orEmpty())
    }?.let { return it }
    val params = LinkedHashMap<String, String>()
    val tagValues = LinkedHashSet<String>()
    collectHanimeParams(request, params, tagValues)
    if (page > 1) {
        params["page"] = page.toString()
    }
    val pairs = buildList {
        params.forEach { (k, v) -> add(k to v) }
        tagValues.forEach { tag -> add("tags[]" to tag) }
    }
    val encodedQuery = pairs.joinToString("&") { (k, v) ->
        "${HtmlUrlCleaner.encodeQueryParam(k)}=${HtmlUrlCleaner.encodeQueryParam(v)}"
    }
    return "${baseUrl.trimEnd('/')}/search?$encodedQuery"
}

private fun collectHanimeParams(
    request: FeedRequest,
    params: MutableMap<String, String>,
    tagValues: MutableSet<String>,
) {
    val query = request.query?.trim().orEmpty()
    val category = request.category?.trim().orEmpty()
    val section = request.section?.trim().orEmpty()

    applyQueryScope(query, request.scope, params, tagValues)
    applySection(section, category, params)

    val f = request.advancedFilters
    applyAdvancedFilters(f, params)
    f.includeTags.map { it.trim() }.filter { it.isNotEmpty() }.forEach { tagValues.add(it) }

    val mappedSort = sortToHanime(request.sort)
    val sectionDefaultSort = section.takeIf { it.isNotEmpty() }
        ?.let { id -> HanimeSitePlugin.DESCRIPTOR.sections.firstOrNull { it.id == id }?.defaultSort }
    val explicitSort = request.sort != FeedSort.DEFAULT &&
        (sectionDefaultSort == null || request.sort != sectionDefaultSort)
    if (mappedSort.isNotEmpty() && (explicitSort || params["sort"] == null || section.isEmpty() || section == "recent")) {
        params["sort"] = mappedSort
    }
    if (params["genre"] == null && params["query"] == null && tagValues.isEmpty() && params["sort"] == null) {
        params["sort"] = "最新上市"
    }
}

private fun applyQueryScope(
    query: String,
    scope: SearchScope,
    params: MutableMap<String, String>,
    tagValues: MutableSet<String>,
) {
    if (query.isEmpty()) return
    when (scope) {
        SearchScope.TAG -> tagValues.add(query)
        SearchScope.AUTHOR -> params["brands[]"] = query
        SearchScope.ALL, SearchScope.CHARACTER -> params["query"] = query
    }
}

private fun applySection(
    section: String,
    category: String,
    params: MutableMap<String, String>,
) {
    when {
        category.isNotEmpty() -> params["genre"] = category
        section in HanimeSitePlugin.genreKeys -> params["genre"] = section
        section.isNotEmpty() -> HanimeSitePlugin.sortKeyMap[section]?.let { params["sort"] = it }
    }
}

private fun applyAdvancedFilters(
    f: com.raven.app.core.model.AdvancedSearchFilters,
    params: MutableMap<String, String>,
) {
    val filterCategory = f.category?.trim().orEmpty()
    if (filterCategory.isNotEmpty() && params["genre"] == null) {
        params["genre"] = filterCategory
    }
    val filterBrand = f.brand?.trim().orEmpty()
    if (filterBrand.isNotEmpty() && params["brands[]"] == null) {
        params["brands[]"] = filterBrand
    }
    val filterYear = f.year
    if (filterYear != null && filterYear > 0) {
        params["year"] = "$filterYear 年"
    }
    val filterMonth = f.month
    if (filterMonth != null && filterMonth > 0) {
        params["month"] = "$filterMonth 月"
    }
    val minMinutes = f.minDurationMinutes?.takeIf { it > 0 } ?: 0
    val maxMinutes = f.maxDurationMinutes?.takeIf { it > 0 } ?: 0
    when {
        minMinutes > 0 && maxMinutes >= minMinutes -> params["duration"] = "$minMinutes - $maxMinutes 分鐘"
        minMinutes > 0 -> params["duration"] = "$minMinutes 分鐘 +"
        maxMinutes > 0 -> params["duration"] = "0 - $maxMinutes 分鐘"
    }
}

private fun nativeAccountUrl(
    baseUrl: String,
    section: String,
    accountUserId: String?,
    page: Int,
): String? {
    // Native account surfaces: /user/<uid>/likes | saves | SL (see Han1meViewer MyListType).
    val nativeAccountPath = when (section) {
        "my_likes" -> "likes"
        "my_saves" -> "saves"
        "my_subscriptions" -> "SL"
        else -> null
    } ?: return null
    // Account pages live outside /search, so the caller supplies the resolved user id.
    val uid = accountUserId?.trim().orEmpty().ifBlank {
        throw SiteException.AuthRequired(
            "请先登录 Hanime1 账号以查看该分区", siteId = SiteId.HANIME1,
        )
    }
    return buildString {
        append(baseUrl.trimEnd('/'))
        append("/user/").append(uid).append('/').append(nativeAccountPath)
        if (page > 1) append("?page=").append(page)
    }
}

private fun sortToHanime(sort: FeedSort): String = when (sort) {
    FeedSort.NEWEST -> "最新上傳"
    FeedSort.VIEWS -> "觀看次數"
    FeedSort.VIEWS_TODAY -> "本日排行"
    FeedSort.VIEWS_WEEK -> "本週排行"
    FeedSort.VIEWS_MONTH -> "本月排行"
    FeedSort.LIKES, FeedSort.RATING -> "讚好比例"
    FeedSort.DURATION -> "時長最長"
    FeedSort.POPULAR, FeedSort.RANDOM, FeedSort.TRENDING -> "本日排行"
    FeedSort.RELEVANCE, FeedSort.DEFAULT, FeedSort.OLDEST -> ""
}

/**
 * Hanime1 renders its signed-in header with an `/user/<uid>` link; that numeric id is what
 * the native `/user/<uid>/likes|saves|SL` sections need. Returns null on anonymous pages.
 */
internal fun extractUserId(html: String): String? =
    RustParsers.request(429, { int(3); text(html) }) { text() }?.let(::userIdFromHref)

internal fun extractUserId(doc: Document): String? =
    doc.select("a#user-modal-trigger[href]").singleOrNull()?.absUrl("href")?.let(::userIdFromHref)

internal fun userIdFromHref(href: String): String? {
    val uri = UrlSanitizer.parseUriOrNull(href) ?: return null
    if (!UrlSanitizer.isHttpsUrl(href) || !HanimeSitePlugin.DESCRIPTOR.matchesHost(uri.host.orEmpty())) return null
    return USER_ID_REGEX.matchEntire(uri.rawPath.trimEnd('/'))?.groupValues?.get(1)
}

internal fun persistAccountUserId(store: SiteSessionStore, userId: String?) {
    if (userId.isNullOrBlank()) return
    store.saveSecret(SiteId.HANIME1, HanimeAuthProvider.HANIME_USER_ID_KEY, userId)
}
}
