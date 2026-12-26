package com.raven.app.sites.video

import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.SearchScope
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.appendPageQuery
import java.util.Locale

internal object PornhubRoutes {

val specialCategories = setOf("described-video", "hd", "interactive", "popularwithwomen", "sfw", "transgender", "vr")

private val viewKeyRegex = Regex("^[0-9a-z]{8,24}$", RegexOption.IGNORE_CASE)
private val slugCleanupRegex = Regex("[^a-z0-9_-]+")

internal fun resolveFeedUrl(request: FeedRequest, baseUrl: String = PornhubSitePlugin.BASE_URL): String {
    VideoFeedRoute.Pornhub.url(request, baseUrl)?.let { return it }
    val base = baseUrl.trimEnd('/')
    val page = request.page.coerceAtLeast(1)

    val query = request.query?.trim().orEmpty()
    val category = request.category?.trim().orEmpty()
    val section = request.section?.trim().orEmpty()

    if (query.isNotEmpty()) {
        val searchOrder = when (request.sort) {
            FeedSort.NEWEST -> "&o=mr"
            FeedSort.VIEWS, FeedSort.POPULAR -> "&o=mv"
            FeedSort.RATING, FeedSort.LIKES -> "&o=tr"
            FeedSort.DURATION -> "&o=lg"
            else -> ""
        }
        val durationParams = buildSearchDurationParams(
            minMinutes = request.advancedFilters.minDurationMinutes,
            maxMinutes = request.advancedFilters.maxDurationMinutes,
        )
        if (request.scope == SearchScope.AUTHOR) {
            val candidates = resolveAuthorCandidateUrls(request, base)
            if (candidates.isNotEmpty()) return candidates.first()
        }
        // Pornhub answers `&t=tag` with HTTP 404 on the live site (device-verified 2026-12-17); the
        // plain keyword search URL is the only working route for TAG queries too.
        val searchUrl = "$base/video/search?search=${HtmlUrlCleaner.encodeQueryParam(query)}"
        return appendPageQuery("$searchUrl$searchOrder$durationParams", page)
    }
    if (category.isNotEmpty()) {
        if (section == "playlist" && category.all { it in '0'..'9' }) return appendPageQuery("$base/playlist/$category", page)
        if (section == "special" && category in specialCategories) return appendPageQuery("$base/$category", page)
        val categoryOrder = sortToOrderCode(request.sort)
        return if (category.all(Char::isDigit)) {
            val orderPart = if (categoryOrder != null) "&o=$categoryOrder" else ""
            appendPageQuery("$base/video?c=$category$orderPart", page)
        } else {
            val encodedCat = HtmlUrlCleaner.encodePathSegment(category)
            if (categoryOrder != null) {
                appendPageQuery("$base/categories/$encodedCat?o=$categoryOrder", page)
            } else {
                appendPageQuery("$base/categories/$encodedCat", page)
            }
        }
    }
    val order = when {
        section == "featured" -> "ht"
        section == "mostviewed" -> "mv"
        section == "toprated" -> "tr"
        section == "longest" -> "lg"
        request.sort == FeedSort.TRENDING -> "ht"
        request.sort == FeedSort.VIEWS || request.sort == FeedSort.POPULAR -> "mv"
        request.sort == FeedSort.RATING || request.sort == FeedSort.LIKES -> "tr"
        request.sort == FeedSort.DURATION -> "lg"
        else -> "cm"
    }
    return appendPageQuery("$base/video?o=$order", page)
}

private fun buildSearchDurationParams(minMinutes: Int?, maxMinutes: Int?): String = buildString {
    val minBucket = when {
        minMinutes == null || minMinutes < 10 -> null
        minMinutes >= 30 -> 30
        minMinutes >= 20 -> 20
        else -> 10
    }
    val maxBucket = when {
        maxMinutes == null || maxMinutes <= 0 || maxMinutes > 30 -> null
        maxMinutes <= 10 -> 10
        maxMinutes <= 20 -> 20
        else -> 30
    }
    if (minBucket != null) append("&min_duration=").append(minBucket)
    if (maxBucket != null && (minBucket == null || maxBucket >= minBucket)) {
        append("&max_duration=").append(maxBucket)
    }
}

private fun sortToOrderCode(sort: FeedSort): String? = when (sort) {
    FeedSort.TRENDING -> "ht"
    FeedSort.VIEWS, FeedSort.POPULAR -> "mv"
    FeedSort.RATING, FeedSort.LIKES -> "tr"
    FeedSort.DURATION -> "lg"
    else -> null
}

internal fun parseOrderSort(raw: String?): FeedSort = when (raw?.lowercase()) {
    "ht" -> FeedSort.TRENDING
    "mv" -> FeedSort.VIEWS
    "tr" -> FeedSort.RATING
    "lg" -> FeedSort.DURATION
    "cm", "mr" -> FeedSort.NEWEST
    else -> FeedSort.DEFAULT
}

internal fun resolveAuthorCandidateUrls(
    request: FeedRequest,
    baseUrl: String = PornhubSitePlugin.BASE_URL,
): List<String> {
    VideoFeedRoute.PornhubAuthors.authorUrls(request, baseUrl)?.let { return it }
    val base = baseUrl.trimEnd('/')
    val query = request.query?.trim().orEmpty()
    val page = request.page.coerceAtLeast(1)
    val primarySlug = slugify(query)
    if (primarySlug.isEmpty()) return emptyList()
    val slugVariants = buildList {
        add(primarySlug)
        if ('_' in primarySlug) {
            val dashed = primarySlug.replace('_', '-')
            if (dashed.isNotEmpty() && dashed !in this) add(dashed)
        }
    }
    val section = request.section?.trim()?.lowercase(Locale.ROOT).orEmpty()
    val typeOrder = when (section) {
        "model" -> listOf("model", "pornstar")
        "pornstar" -> listOf("pornstar", "model")
        "channels" -> listOf("channels")
        "users" -> listOf("users")
        else -> listOf("model", "pornstar", "channels", "users")
    }
    return buildList {
        for (slug in slugVariants) {
            for (type in typeOrder) {
                add(appendPageQuery("$base/$type/$slug/videos", page))
            }
            for (type in typeOrder) {
                add(appendPageQuery("$base/$type/$slug", page))
            }
        }
    }.distinct()
}

private fun slugify(raw: String): String =
    raw.trim().lowercase(Locale.ROOT).replace(slugCleanupRegex, "-").trim('-')

internal fun feedTitle(request: FeedRequest): String {
    val query = request.query?.trim().orEmpty()
    if (query.isNotEmpty()) {
        return when (request.scope) {
            SearchScope.TAG -> "标签 · $query"
            SearchScope.AUTHOR -> "演员 · $query"
            else -> query
        }
    }
    if (request.section == "playlist") return "播放列表 · 当前公开结果"
    if (!request.category.isNullOrBlank()) return "分类"
    val sec = request.section?.trim().orEmpty()
    return PornhubSitePlugin.DESCRIPTOR.sections.firstOrNull { it.id == sec }?.title ?: when (request.sort) {
        FeedSort.TRENDING -> "热门精选"
        FeedSort.VIEWS, FeedSort.POPULAR -> "最多播放"
        FeedSort.RATING, FeedSort.LIKES -> "评分最高"
        FeedSort.DURATION -> "最长时长"
        else -> "最新"
    }
}

internal fun extractViewKey(raw: String): String? {
    if (raw.isBlank()) return null
    val uri = UrlSanitizer.parseUriOrNull(raw.trim()) ?: return null
    val host = uri.host?.lowercase(Locale.ROOT) ?: return null
    if (!PornhubSitePlugin.DESCRIPTOR.matchesHost(host)) return null
    val queryKey = VideoSiteSupport.queryParam(uri, "viewkey")
    val candidate = queryKey ?: run {
        val segments = VideoSiteSupport.pathSegments(uri)
        if (segments.size >= 2 && segments[0].equals("embed", ignoreCase = true)) {
            segments[1]
        } else {
            null
        }
    }
    return candidate?.takeIf { viewKeyRegex.matches(it) }
}
}
