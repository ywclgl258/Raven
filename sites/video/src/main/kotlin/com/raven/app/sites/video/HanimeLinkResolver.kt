package com.raven.app.sites.video

import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.ResolvedLink

private val yearExtractRegex = Regex("(\\d{4})")
private val monthExtractRegex = Regex("(\\d{1,2})")

internal fun buildHanimeLinkResolver(descriptor: SiteDescriptor): LinkResolver = object : LinkResolver {
    override fun canHandle(url: String): Boolean {
        val host = UrlSanitizer.extractHost(url) ?: return false
        return descriptor.matchesHost(host)
    }

    override fun canonicalize(url: String): String? {
        if (!canHandle(url)) return null
        HanimeSitePlugin.videoId(url)?.let { id -> return "${HanimeSitePlugin.BASE_URL}/watch?v=$id" }
        return UrlSanitizer.normalizeHttpsUrl(url)
    }

    override fun resolve(url: String): ResolvedLink? {
        if (!canHandle(url)) return null
        val uri = UrlSanitizer.parseUriOrNull(url) ?: return null
        HanimeSitePlugin.videoId(url)?.let { id ->
            return ResolvedLink.Video(
                siteId = SiteId.HANIME1,
                id = id,
                canonicalUrl = "${HanimeSitePlugin.BASE_URL}/watch?v=$id",
            )
        }
        val params = VideoSiteSupport.parseQueryParams(uri)
        val tags = params["tags[]"].orEmpty().filter { it.isNotBlank() }
        val genre = params["genre"]?.firstOrNull()?.takeIf { it.isNotBlank() }
        val query = params["query"]?.firstOrNull()?.takeIf { it.isNotBlank() }
        val brand = params["brands[]"]?.firstOrNull()?.takeIf { it.isNotBlank() }
        val year = params["year"]?.firstOrNull()?.let { yearExtractRegex.find(it)?.groupValues?.get(1)?.toIntOrNull() }
        val month = params["month"]?.firstOrNull()?.let { monthExtractRegex.find(it)?.groupValues?.get(1)?.toIntOrNull() }
        val page = params["page"]?.firstOrNull()?.toIntOrNull()?.coerceAtLeast(1) ?: 1
        val sortParam = params["sort"]?.firstOrNull()
        val mappedSection = HanimeSitePlugin.sortKeyMap.entries.firstOrNull { it.value == sortParam }?.key

        val filters = AdvancedSearchFilters(
            includeTags = if (query != null) tags else tags.drop(1),
            category = if (query != null || tags.isNotEmpty()) genre else null,
            brand = brand,
            year = year,
            month = month,
        )

        val resolvedSort = parseHanimeSort(sortParam)
        return when {
            query != null -> ResolvedLink.Feed(
                FeedRequest(
                    siteId = SiteId.HANIME1,
                    query = query,
                    scope = SearchScope.ALL,
                    sort = resolvedSort ?: FeedSort.RELEVANCE,
                    page = page,
                    advancedFilters = filters,
                ),
            )
            tags.isNotEmpty() -> ResolvedLink.Feed(
                FeedRequest(
                    siteId = SiteId.HANIME1,
                    query = tags.first(),
                    scope = SearchScope.TAG,
                    sort = resolvedSort ?: FeedSort.DEFAULT,
                    page = page,
                    advancedFilters = filters,
                ),
            )
            genre != null -> ResolvedLink.Feed(
                FeedRequest(
                    siteId = SiteId.HANIME1,
                    category = genre,
                    sort = resolvedSort ?: FeedSort.DEFAULT,
                    page = page,
                    advancedFilters = filters,
                ),
            )
            mappedSection != null -> ResolvedLink.Feed(
                FeedRequest(
                    siteId = SiteId.HANIME1,
                    section = mappedSection,
                    page = page,
                    advancedFilters = filters,
                ),
            )
            brand != null || year != null || month != null -> ResolvedLink.Feed(
                FeedRequest(
                    siteId = SiteId.HANIME1,
                    page = page,
                    advancedFilters = filters,
                ),
            )
            else -> null
        }
    }
}

private fun parseHanimeSort(raw: String?): FeedSort? = when (raw) {
    "最新上市", "最新上傳" -> FeedSort.NEWEST
    "觀看次數" -> FeedSort.VIEWS
    "讚好比例" -> FeedSort.LIKES
    "時長最長" -> FeedSort.DURATION
    "本日排行" -> FeedSort.VIEWS_TODAY
    "本週排行" -> FeedSort.VIEWS_WEEK
    "本月排行" -> FeedSort.VIEWS_MONTH
    else -> null
}
