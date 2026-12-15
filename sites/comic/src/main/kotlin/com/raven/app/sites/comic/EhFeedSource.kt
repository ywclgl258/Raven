package com.raven.app.sites.comic

import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.HomeFeed
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteException
import com.raven.app.core.sitespi.SiteHttpResponse

/**
 * Feed/search request handling for [EhSharedEngine].
 */

internal suspend fun EhSharedEngine.ehLoadHome(language: ComicLanguage): HomeFeed {
    val page = ehLoadFeed(
        FeedRequest(
            siteId = siteId,
            section = "latest",
            language = language,
            page = 1,
        ),
    )
    return HomeFeed(siteId = siteId, primaryFeedPage = page)
}

internal suspend fun EhSharedEngine.ehLoadFeed(request: FeedRequest): FeedPage = ehExecuteFeed(request)

internal suspend fun EhSharedEngine.ehSearch(request: FeedRequest): FeedPage =
    ehExecuteFeed(request, allowTagExclusions = supportsExcludeTags(request.scope))

private suspend fun EhSharedEngine.ehExecuteFeed(request: FeedRequest, allowTagExclusions: Boolean = false): FeedPage {
    requireAccess()
    val url = feedQuery.resolveFeedUrl(request, allowTagExclusions)
    val watched = request.section == "watched"
    if (watched && !EhSharedEngine.hasValidIdentity(sessionStore.getCookies(accountSiteId))) {
        throw SiteException.AuthRequired("请登录后查看我的关注", siteId = siteId)
    }
    val response = fetchHtmlResponse(url, allowCache = !watched)
    val baseUrl = validateFeedResponse(response, url, request)
    val isPopular = feedQuery.isPopularRequest(request)
    val clientLanguage = if (isPopular) request.language else ComicLanguage.ALL
    return parseFeed(
        body = response.bodyText(),
        baseUrl = baseUrl,
        page = request.page.coerceAtLeast(1),
        clientLanguage = clientLanguage,
        heading = feedQuery.feedHeading(request),
    )
}

private fun EhSharedEngine.validateFeedResponse(response: SiteHttpResponse, url: String, request: FeedRequest): String {
    if (response.header("cf-mitigated").equals("challenge", ignoreCase = true)) {
        throw SiteException.Forbidden(true, "原站要求完成浏览器验证", siteId = siteId)
    }
    // An encoded search can exceed the external URL limit. Only our own unchanged first-page
    // request can drop its generated query. Redirects and site-supplied cursors stay strict.
    val target = ComicUrl.parseStrictHttps(response.finalUrl)
        ?: if (response.finalUrl == url && request.cursor.isNullOrBlank()) {
            ComicUrl.parseStrictHttps(url.substringBefore('?'))
        } else null
    if (target?.queryParameter("act").equals("Login", ignoreCase = true)) {
        throw SiteException.AuthRequired("请重新登录后查看原站列表", siteId = siteId)
    }
    if (target == null || !descriptor.matchesHost(target.host) || target.isEhWatched != (request.section == "watched")) {
        throw SiteException.ParseError("原站返回的地址与当前列表不符，请刷新列表", siteId = siteId)
    }
    return target.toString()
}

internal fun EhSharedEngine.ehSupportedSorts(request: FeedRequest): List<FeedSort> = listOf(FeedSort.NEWEST)

internal fun EhSharedEngine.ehSupportedSearchSorts(scope: SearchScope): List<FeedSort> = listOf(FeedSort.NEWEST)
